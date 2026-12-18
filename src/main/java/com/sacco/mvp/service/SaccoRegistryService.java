package com.sacco.mvp.service;

import com.sacco.mvp.support.ResourceTableSort;

import com.sacco.mvp.domain.RegisteredSacco;
import com.sacco.mvp.domain.SaccoAccessStatus;
import com.sacco.mvp.domain.SaccoSettings;
import com.sacco.mvp.domain.SaccoStation;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.repository.RegisteredSaccoRepository;
import com.sacco.mvp.repository.SaccoSettingsRepository;
import com.sacco.mvp.repository.SaccoStationRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SaccoRegistryService {
    private final RegisteredSaccoRepository registeredSaccoRepository;
    private final SaccoStationRepository saccoStationRepository;
    private final SaccoSettingsRepository saccoSettingsRepository;
    private final SaccoLogoStorageService saccoLogoStorageService;
    private final SmsUnitTransactionService smsUnitTransactionService;
    private final AuditService auditService;
    private final JdbcTemplate jdbcTemplate;
    private volatile List<RegisteredSaccoView> registeredSaccoCache;

    public List<RegisteredSaccoView> listRegisteredSaccos() {
        List<RegisteredSaccoView> cached = registeredSaccoCache;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (registeredSaccoCache == null) {
                registeredSaccoCache = loadRegisteredSaccos();
            }
            return registeredSaccoCache;
        }
    }

    public List<RegisteredSaccoView> listRegisteredSaccosFresh() {
        return loadRegisteredSaccos();
    }

    public java.util.Optional<RegisteredSaccoView> findRegisteredSaccoView(String saccoId) {
        return registeredSaccoRepository.findById(normalizeSaccoId(saccoId))
            .filter(RegisteredSacco::isActive)
            .map(this::toRegisteredSaccoView);
    }

    public record AssignedOffice(String saccoId, String saccoName, StationView station) {}

    // The shell only needs the assigned branch. Preserve the registry's ID normalization
    // and the first active case-insensitive match without loading the branch directory.
    @Transactional(readOnly = true)
    public java.util.Optional<AssignedOffice> findAssignedOffice(String saccoId, String stationId) {
        return findActiveSacco(normalizeSaccoId(saccoId)).map(institution -> {
            StationView station = saccoStationRepository
                .findFirstBySaccoIdAndStationIdIgnoreCaseAndActiveTrueOrderByStationIdAsc(institution.getSaccoId(), stationId)
                .map(row -> new StationView(row.getStationId(), row.getAddressLocation()))
                .orElse(null);
            return new AssignedOffice(institution.getSaccoId(), institution.getSaccoName(), station);
        });
    }

    public record LoanTopUpAccessView(String saccoId, String saccoName, boolean loanTopUpEnabled) {
        public String getSaccoId() { return saccoId; }
        public String getSaccoName() { return saccoName; }
        public boolean isLoanTopUpEnabled() { return loanTopUpEnabled; }
    }

    @Transactional(readOnly = true)
    public Page<LoanTopUpAccessView> loanTopUpAccessPage(
            AppUserPrincipal actor, String query, int page, int size) {
        requirePlatformSettingsView(actor);
        String search = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        search = search.substring(0, Math.min(search.length(), 120));
        return registeredSaccoRepository.loanTopUpAccess(null, search,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 100))))
            .map(row -> new LoanTopUpAccessView(row.getSaccoId(), row.getSaccoName(), row.isLoanTopUpEnabled()));
    }

    @Transactional(readOnly = true)
    public java.util.Optional<LoanTopUpAccessView> loanTopUpAccess(AppUserPrincipal actor, String saccoId) {
        requirePlatformSettingsView(actor);
        return registeredSaccoRepository.loanTopUpAccess(normalizeSaccoId(saccoId), "", PageRequest.of(0, 1))
            .stream().findFirst()
            .map(row -> new LoanTopUpAccessView(row.getSaccoId(), row.getSaccoName(), row.isLoanTopUpEnabled()));
    }

    private void requirePlatformSettingsView(AppUserPrincipal actor) {
        if (actor == null || !actor.isPlatformIdentity()) {
            throw new AccessDeniedException("Platform settings access required");
        }
        actor.requireClaims(UserClaim.PLATFORM_SETTINGS_VIEW);
    }

    private List<RegisteredSaccoView> loadRegisteredSaccos() {
        List<RegisteredSacco> saccos = registeredSaccoRepository.findByActiveTrueOrderBySaccoNameAsc().stream()
            .filter(sacco -> !"PLATFORM".equalsIgnoreCase(sacco.getSaccoId()))
            .toList();
        if (saccos.isEmpty()) {
            return List.of();
        }
        List<String> saccoIds = saccos.stream().map(RegisteredSacco::getSaccoId).toList();
        Map<String, List<SaccoStation>> stationsBySacco = saccoStationRepository
            .findBySaccoIdInAndActiveTrueOrderBySaccoIdAscStationIdAsc(
                saccoIds)
            .stream()
            .collect(Collectors.groupingBy(SaccoStation::getSaccoId, LinkedHashMap::new, Collectors.toList()));
        Map<String, SaccoSettings> settingsBySacco = saccoSettingsRepository.findBySaccoIdIn(saccoIds).stream()
            .collect(Collectors.toMap(SaccoSettings::getSaccoId, settings -> settings, (left, right) -> left, LinkedHashMap::new));
        return saccos.stream()
            .map(sacco -> toRegisteredSaccoView(
                sacco,
                stationsBySacco.getOrDefault(sacco.getSaccoId(), List.of()),
                settingsBySacco.get(sacco.getSaccoId())))
            .toList();
    }

    private RegisteredSaccoView toRegisteredSaccoView(RegisteredSacco sacco) {
        return toRegisteredSaccoView(
            sacco,
            saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc(sacco.getSaccoId()),
            saccoSettingsRepository.findById(sacco.getSaccoId()).orElse(null));
    }

    private RegisteredSaccoView toRegisteredSaccoView(RegisteredSacco sacco, List<SaccoStation> stations, SaccoSettings settings) {
        return new RegisteredSaccoView(
            sacco.getSaccoId(),
            sacco.getSaccoName(),
            stations.stream()
                .map(station -> new StationView(station.getStationId(), station.getAddressLocation()))
                .toList(),
            saccoLogoStorageService.hasLogo(sacco.getSaccoId()),
            saccoLogoStorageService.publicLogoUrl(sacco.getSaccoId(), sacco.getUpdatedAt()),
            aggregateStationAccess(stations),
            settings == null || settings.isLoanTopUpEnabled()
        );
    }

    public void invalidateRegisteredSaccoCache() {
        registeredSaccoCache = null;
    }

    private SaccoAccessStatus aggregateStationAccess(List<SaccoStation> stations) {
        if (stations == null || stations.isEmpty()) {
            return SaccoAccessStatus.ACTIVE;
        }
        if (stations.stream().anyMatch(SaccoStation::isAccessSuspended)) {
            return SaccoAccessStatus.SUSPENDED;
        }
        if (stations.stream().anyMatch(station -> station.getResolvedAccessStatus() == SaccoAccessStatus.PAYMENT_DUE)) {
            return SaccoAccessStatus.PAYMENT_DUE;
        }
        return SaccoAccessStatus.ACTIVE;
    }

    public RegisteredSacco resolveRegisteredSacco(String saccoId) {
        return registeredSaccoRepository.findById(normalizeSaccoId(saccoId))
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("Select a SACCO ID from the list."));
    }

    public java.util.Optional<RegisteredSacco> findActiveSacco(String saccoId) {
        return saccoId == null
            ? java.util.Optional.empty()
            : registeredSaccoRepository.findById(saccoId).filter(RegisteredSacco::isActive);
    }

    @Transactional(readOnly = true)
    public java.util.Optional<String> notificationInstitutionName(String saccoId) {
        if (saccoId == null || saccoId.isBlank() || "PLATFORM".equalsIgnoreCase(saccoId.trim())) {
            return java.util.Optional.empty();
        }
        return registeredSaccoRepository.findById(saccoId.trim())
            .map(RegisteredSacco::getSaccoName).map(String::trim).filter(name -> !name.isBlank());
    }

    public java.util.Optional<String> externalSaccoName(String saccoId) {
        return saccoId == null
            ? java.util.Optional.empty()
            : saccoSettingsRepository.findById(saccoId)
                .map(SaccoSettings::getExternalSaccoName)
                .filter(name -> name != null && !name.isBlank());
    }

    public java.util.Optional<String> defaultLanguage(String saccoId) {
        return saccoId == null || saccoId.isBlank()
            ? java.util.Optional.empty()
            : saccoSettingsRepository.findById(saccoId).map(SaccoSettings::getDefaultLanguage);
    }

    public java.util.Optional<SaccoStation> findStation(String saccoId, String stationId) {
        return saccoId == null || stationId == null
            ? java.util.Optional.empty()
            : saccoStationRepository.findBySaccoIdAndStationId(saccoId, stationId);
    }

    /**
     * Name printed on exported loan documents: the registry name when set,
     * otherwise the externally sourced SACCO name, otherwise the raw SACCO ID.
     */
    public String documentSaccoName(String saccoId) {
        if (saccoId == null || saccoId.isBlank()) {
            return "SACCO";
        }
        return registeredSaccoRepository.findById(saccoId)
            .filter(registeredSacco -> registeredSacco.getSaccoName() != null && !registeredSacco.getSaccoName().isBlank())
            .map(registeredSacco -> registeredSacco.getSaccoName().trim())
            .or(() -> externalSaccoName(saccoId).map(String::trim))
            .orElse(saccoId);
    }

    @Transactional(readOnly=true)
    public List<String> openBranchIds(String institution) {
        return saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc(institution).stream()
            .filter(branch -> !branch.isAccessSuspended()).map(SaccoStation::getStationId).toList();
    }

    @Transactional(readOnly=true)
    public org.springframework.data.domain.Slice<BranchSummary> branches(String institution,String onlyBranch,int page,String column,org.springframework.data.domain.Sort.Direction direction) {
        var sort=org.springframework.data.domain.Sort.by(direction,column).and(ResourceTableSort.secondarySort(
            "branch-register", java.util.Map.of("id","stationId","location","addressLocation","status","accessStatus")));
        if(!column.equals("stationId")) sort=sort.and(org.springframework.data.domain.Sort.by("stationId"));
        return saccoStationRepository.branchPage(institution,onlyBranch,org.springframework.data.domain.PageRequest.of(page,25,sort))
            .map(branch -> new BranchSummary(branch.getStationId(),branch.getAddressLocation(),branch.isActive(),branch.isAccessSuspended()));
    }

    public record BranchSummary(String id,String location,boolean active,boolean suspended) {}

    @Transactional
    public void editBranchLocation(String institution,String branch,String location,UUID actor) {
        String address=normalizeAddressLocation(location);
        if(address==null) throw new IllegalArgumentException("branches.error.location");
        lockAccountingSetup(institution);
        var station=saccoStationRepository.findBySaccoIdAndStationId(institution,branch)
            .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Branch unavailable"));
        if(java.util.Objects.equals(station.getAddressLocation(),address)) return;
        var before=java.util.Map.of("location",java.util.Objects.toString(station.getAddressLocation(),""));
        station.setAddressLocation(address);
        station.setUpdatedAt(OffsetDateTime.now());
        auditService.log("BRANCH",station.getId(),"BRANCH_LOCATION_UPDATED",actor,before,
            java.util.Map.of("saccoId",institution,"stationId",branch,"location",address));
        invalidateRegisteredSaccoCache();
    }

    public List<String> institutionBranchIds(String institution) {
        return saccoStationRepository.findBySaccoIdOrderByStationIdAsc(institution).stream()
            .map(SaccoStation::getStationId).toList();
    }

    public List<String> activeStations(String saccoId) {
        return saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc(normalizeSaccoId(saccoId)).stream()
            .map(SaccoStation::getStationId)
            .toList();
    }

    public String requireStationForSacco(String saccoId, String stationId) {
        String normalizedStationId = normalizeStationId(stationId);
        if (normalizedStationId == null) {
            throw new IllegalStateException("Select a station ID.");
        }
        return saccoStationRepository.findBySaccoIdAndStationIdAndActiveTrue(normalizeSaccoId(saccoId), normalizedStationId)
            .map(SaccoStation::getStationId)
            .orElseThrow(() -> new IllegalStateException("Select a valid station ID for the chosen SACCO."));
    }

    @Transactional
    public void registerSacco(String saccoId, String saccoName, String stationIdsText) {
        registerSacco(saccoId, saccoName, stationIdsText, null);
    }

    @Transactional
    public RegisteredSacco registerSacco(String saccoName, String stationIdsText, MultipartFile logoFile) {
        String generatedSaccoId = nextGeneratedSaccoId();
        registerSacco(generatedSaccoId, saccoName, stationIdsText, logoFile);
        return registeredSaccoRepository.findById(generatedSaccoId)
            .orElseThrow(() -> new IllegalStateException("SACCO was not saved."));
    }

    @Transactional
    public void registerSacco(String saccoId, String saccoName, String stationIdsText, MultipartFile logoFile) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        String normalizedSaccoName = normalizeSaccoName(saccoName);
        LinkedHashSet<String> stationIds = parseStationIds(stationIdsText);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("Enter a SACCO ID.");
        }
        if (normalizedSaccoName == null) {
            throw new IllegalStateException("Enter a SACCO name.");
        }
        if (stationIds.isEmpty()) {
            throw new IllegalStateException("Enter at least one station ID.");
        }

        lockAccountingSetup(normalizedSaccoId);
        OffsetDateTime now = OffsetDateTime.now();
        upsertSacco(normalizedSaccoId, normalizedSaccoName, stationIds, now, false);
        saccoLogoStorageService.store(normalizedSaccoId, logoFile);
        invalidateRegisteredSaccoCache();
    }

    @Transactional
    public void updateSacco(String saccoId, String saccoName, String stationIdsText) {
        updateSacco(saccoId, saccoName, stationIdsText, null);
    }

    @Transactional
    public void updateSacco(String saccoId, String saccoName, String stationIdsText, MultipartFile logoFile) {
        updateSacco(saccoId, saccoName, stationIdsText, Map.of(), logoFile);
    }

    @Transactional
    public void updateSacco(String saccoId,
                            String saccoName,
                            String stationIdsText,
                            Map<String, String> stationAddressLocations,
                            MultipartFile logoFile) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        String normalizedSaccoName = normalizeSaccoName(saccoName);
        LinkedHashSet<String> stationIds = parseStationIds(stationIdsText);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        if (normalizedSaccoName == null) {
            throw new IllegalStateException("Enter a SACCO name.");
        }
        if (stationIds.isEmpty()) {
            throw new IllegalStateException("Enter at least one station ID.");
        }

        lockAccountingSetup(normalizedSaccoId);
        upsertSacco(normalizedSaccoId, normalizedSaccoName, stationIds, OffsetDateTime.now(), true);
        updateStationAddressLocations(normalizedSaccoId, stationAddressLocations, OffsetDateTime.now());
        saccoLogoStorageService.store(normalizedSaccoId, logoFile);
        invalidateRegisteredSaccoCache();
    }

    @Transactional
    public void updateStationsOnly(String saccoId, String stationIdsText) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        LinkedHashSet<String> stationIds = parseStationIds(stationIdsText);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        if (stationIds.isEmpty()) {
            throw new IllegalStateException("Enter at least one station ID.");
        }

        lockAccountingSetup(normalizedSaccoId);
        RegisteredSacco sacco = registeredSaccoRepository.findById(normalizedSaccoId)
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("SACCO not found."));
        upsertSacco(normalizedSaccoId, sacco.getSaccoName(), stationIds, OffsetDateTime.now(), true);
        invalidateRegisteredSaccoCache();
    }

    @Transactional
    public void updateLogoOnly(String saccoId, MultipartFile logoFile, UUID actorMemberId) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        if (logoFile == null || logoFile.isEmpty()) {
            throw new IllegalStateException("Choose a logo image before saving.");
        }
        RegisteredSacco sacco = registeredSaccoRepository.findById(normalizedSaccoId)
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("SACCO not found."));
        Map<String, Object> before = Map.of(
            "saccoId", sacco.getSaccoId(),
            "hasLogo", saccoLogoStorageService.hasLogo(normalizedSaccoId),
            "updatedAt", sacco.getUpdatedAt()
        );
        saccoLogoStorageService.store(normalizedSaccoId, logoFile);
        sacco.setUpdatedAt(OffsetDateTime.now());
        registeredSaccoRepository.save(sacco);
        invalidateRegisteredSaccoCache();
        auditService.log("REGISTERED_SACCO", null, "ADMIN_UPDATE_SACCO_LOGO", actorMemberId, before, Map.of(
            "saccoId", sacco.getSaccoId(),
            "hasLogo", true,
            "updatedAt", sacco.getUpdatedAt()
        ));
    }

    @Transactional
    public void updateLoanTopUpFeature(String saccoId, boolean enabled, UUID actorMemberId) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        RegisteredSacco sacco = registeredSaccoRepository.findById(normalizedSaccoId)
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("SACCO not found."));
        OffsetDateTime now = OffsetDateTime.now();
        SaccoSettings settings = saccoSettingsRepository.findById(normalizedSaccoId)
            .orElseGet(() -> newDefaultSettings(
                normalizedSaccoId,
                sacco.getSaccoName(),
                saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc(normalizedSaccoId).stream()
                    .map(SaccoStation::getStationId)
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Add at least one active station before updating SACCO settings.")),
                now
            ));
        boolean before = settings.isLoanTopUpEnabled();
        settings.setLoanTopUpEnabled(enabled);
        settings.setUpdatedAt(now);
        saccoSettingsRepository.save(settings);
        invalidateRegisteredSaccoCache();
        auditService.log("SACCO_SETTINGS", null, "SACCO_LOAN_TOP_UP_FEATURE_UPDATED", actorMemberId,
            Map.of("saccoId", normalizedSaccoId, "loanTopUpEnabled", before),
            Map.of("saccoId", normalizedSaccoId, "loanTopUpEnabled", enabled));
    }

    @Transactional
    public void removeLogoOnly(String saccoId, UUID actorMemberId) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        RegisteredSacco sacco = registeredSaccoRepository.findById(normalizedSaccoId)
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("SACCO not found."));
        Map<String, Object> before = Map.of(
            "saccoId", sacco.getSaccoId(),
            "hasLogo", saccoLogoStorageService.hasLogo(normalizedSaccoId),
            "updatedAt", sacco.getUpdatedAt()
        );
        saccoLogoStorageService.delete(normalizedSaccoId);
        sacco.setUpdatedAt(OffsetDateTime.now());
        registeredSaccoRepository.save(sacco);
        invalidateRegisteredSaccoCache();
        auditService.log("REGISTERED_SACCO", null, "ADMIN_REMOVE_SACCO_LOGO", actorMemberId, before, Map.of(
            "saccoId", sacco.getSaccoId(),
            "hasLogo", false,
            "updatedAt", sacco.getUpdatedAt()
        ));
    }

    @Transactional
    public void addStation(String saccoId, String stationId, String addressLocation) {
        String normalizedSaccoId = normalizeSaccoId(saccoId);
        String normalizedStationId = normalizeStationId(stationId);
        String normalizedAddressLocation = normalizeAddressLocation(addressLocation);
        if (normalizedSaccoId == null) {
            throw new IllegalStateException("SACCO ID is required.");
        }
        if (normalizedStationId == null) {
            throw new IllegalStateException("Enter a station ID.");
        }
        if (normalizedAddressLocation == null) {
            throw new IllegalStateException("Enter the station address or location.");
        }

        lockAccountingSetup(normalizedSaccoId);
        RegisteredSacco sacco = registeredSaccoRepository.findById(normalizedSaccoId)
            .filter(RegisteredSacco::isActive)
            .orElseThrow(() -> new IllegalStateException("SACCO not found."));

        LinkedHashSet<String> stationIds = saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc(normalizedSaccoId).stream()
            .map(SaccoStation::getStationId)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        if (!stationIds.add(normalizedStationId)) {
            throw new IllegalStateException("That station ID is already saved.");
        }

        upsertSacco(normalizedSaccoId, sacco.getSaccoName(), stationIds, OffsetDateTime.now(), true);
        SaccoStation station = saccoStationRepository.findBySaccoIdAndStationId(normalizedSaccoId, normalizedStationId)
            .orElseThrow(() -> new IllegalStateException("Station was not saved."));
        station.setAddressLocation(normalizedAddressLocation);
        station.setUpdatedAt(OffsetDateTime.now());
        saccoStationRepository.save(station);
        invalidateRegisteredSaccoCache();
    }

    // Same institution metadata boundary as immutable closing/publication sources.
    // Acquire before reading the cohort, then period locks, then release locks.
    private void lockAccountingSetup(String saccoId) {
        jdbcTemplate.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))", "GL_SETUP/" + saccoId);
    }

    private void upsertSacco(String saccoId,
                             String saccoName,
                             LinkedHashSet<String> stationIds,
                             OffsetDateTime now,
                             boolean requireExisting) {
        RegisteredSacco sacco = registeredSaccoRepository.findById(saccoId)
            .orElseGet(() -> {
                if (requireExisting) {
                    throw new IllegalStateException("SACCO not found.");
                }
                return RegisteredSacco.builder()
                    .saccoId(saccoId)
                    .createdAt(now)
                    .build();
            });
        sacco.setSaccoName(saccoName);
        sacco.setActive(true);
        sacco.setUpdatedAt(now);
        registeredSaccoRepository.save(sacco);

        List<SaccoStation> existingStations = saccoStationRepository.findBySaccoIdOrderByStationIdAsc(saccoId);
        Map<String, SaccoStation> existingByStationId = existingStations.stream()
            .collect(Collectors.toMap(SaccoStation::getStationId, station -> station, (left, right) -> left, LinkedHashMap::new));
        Set<String> requestedStations = stationIds.stream().collect(Collectors.toSet());
        for (SaccoStation station : existingStations) {
            boolean shouldStayActive = requestedStations.contains(station.getStationId());
            if (station.isActive() != shouldStayActive) {
                station.setActive(shouldStayActive);
                station.setUpdatedAt(now);
                saccoStationRepository.save(station);
            }
        }

        for (String stationId : stationIds) {
            if (existingByStationId.containsKey(stationId)) {
                smsUnitTransactionService.ensureAccount(saccoId, stationId);
                continue;
            }
            SaccoStation station = SaccoStation.builder()
                    .id(UUID.randomUUID())
                    .saccoId(saccoId)
                    .stationId(stationId)
                    .createdAt(now)
                    .build();
            station.setActive(true);
            station.setUpdatedAt(now);
            saccoStationRepository.save(station);
            smsUnitTransactionService.ensureAccount(saccoId, stationId);
        }

        SaccoSettings settings = saccoSettingsRepository.findById(saccoId)
            .orElseGet(() -> newDefaultSettings(saccoId, saccoName, stationIds.iterator().next(), now));
        settings.setExternalSaccoName(saccoName);
        if (settings.getExternalStationId() == null || !requestedStations.contains(settings.getExternalStationId())) {
            settings.setExternalStationId(stationIds.iterator().next());
        }
        settings.setUpdatedAt(now);
        saccoSettingsRepository.save(settings);
    }

    private SaccoSettings newDefaultSettings(String saccoId, String saccoName, String stationId, OffsetDateTime now) {
        return SaccoSettings.builder()
            .saccoId(saccoId)
            .externalSaccoName(saccoName)
            .externalStationId(stationId)
            .requiredGuarantors(3)
            .boardSize(3)
            .boardQuorum(2)
            .maxLoanSavingsRatio(new BigDecimal("0.3333"))
            .applicationFee(new BigDecimal("15000.00"))
            .loanTopUpEnabled(true)
            .defaultLanguage("en")
            .createdAt(now)
            .build();
    }

    private String nextGeneratedSaccoId() {
        for (int attempts = 0; attempts < 8999; attempts++) {
            Integer nextValue = jdbcTemplate.queryForObject("select nextval('public.sacco_numeric_id_seq')", Integer.class);
            if (nextValue == null) {
                throw new IllegalStateException("Unable to generate a SACCO ID.");
            }
            String candidate = String.format(Locale.ROOT, "%04d", nextValue);
            if (!registeredSaccoRepository.existsById(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No SACCO IDs are available.");
    }

    private void updateStationAddressLocations(String saccoId, Map<String, String> stationAddressLocations, OffsetDateTime now) {
        if (stationAddressLocations == null || stationAddressLocations.isEmpty()) {
            return;
        }
        Map<String, SaccoStation> existingByStationId = saccoStationRepository.findBySaccoIdOrderByStationIdAsc(saccoId).stream()
            .collect(Collectors.toMap(SaccoStation::getStationId, station -> station, (left, right) -> left, LinkedHashMap::new));
        stationAddressLocations.forEach((stationId, addressLocation) -> {
            String normalizedStationId = normalizeStationId(stationId);
            if (normalizedStationId == null) {
                return;
            }
            SaccoStation station = existingByStationId.get(normalizedStationId);
            if (station == null) {
                return;
            }
            String normalizedAddressLocation = normalizeAddressLocation(addressLocation);
            if (!java.util.Objects.equals(station.getAddressLocation(), normalizedAddressLocation)) {
                station.setAddressLocation(normalizedAddressLocation);
                station.setUpdatedAt(now);
                saccoStationRepository.save(station);
            }
        });
    }

    private LinkedHashSet<String> parseStationIds(String stationIdsText) {
        LinkedHashSet<String> stationIds = new LinkedHashSet<>();
        if (stationIdsText == null) {
            return stationIds;
        }
        String[] rawParts = stationIdsText.split("[,\\r\\n]+");
        for (String rawPart : rawParts) {
            String normalized = normalizeStationId(rawPart);
            if (normalized != null) {
                stationIds.add(normalized);
            }
        }
        return stationIds;
    }

    private String normalizeSaccoId(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        return normalized.isBlank() ? null : normalized;
    }

    private String normalizeStationId(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        return normalized.isBlank() ? null : normalized;
    }

    private String normalizeSaccoName(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().replaceAll("\\s+", " ");
        return normalized.isBlank() ? null : normalized;
    }

    private String normalizeAddressLocation(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().replaceAll("\\s+", " ");
        return normalized.isBlank() ? null : normalized;
    }

    public record StationView(String stationId, String addressLocation) {
        public String getStationId() {
            return stationId;
        }

        public String getAddressLocation() {
            return addressLocation;
        }

        public String getAddressLocationLabel() {
            return addressLocation == null || addressLocation.isBlank() ? "Location not set" : addressLocation;
        }

        public String addressLocationLabel() {
            return getAddressLocationLabel();
        }
    }

    public record RegisteredSaccoView(
        String saccoId,
        String saccoName,
        List<StationView> stations,
        boolean hasLogo,
        String logoUrl,
        SaccoAccessStatus accessStatus,
        boolean loanTopUpEnabled
    ) {
        public String getSaccoId() {
            return saccoId;
        }

        public String getSaccoName() {
            return saccoName;
        }

        public List<String> stationIds() {
            return stations == null ? List.of() : stations.stream()
                .map(StationView::stationId)
                .toList();
        }

        public List<String> getStationIds() {
            return stationIds();
        }

        public List<StationView> getStations() {
            return stations == null ? List.of() : stations;
        }

        public boolean isHasLogo() {
            return hasLogo;
        }

        public String getLogoUrl() {
            return logoUrl;
        }

        public SaccoAccessStatus getAccessStatus() {
            return accessStatus == null ? SaccoAccessStatus.ACTIVE : accessStatus;
        }

        public boolean isLoanTopUpEnabled() {
            return loanTopUpEnabled;
        }

        public boolean isAccessSuspended() {
            return getAccessStatus() == SaccoAccessStatus.SUSPENDED;
        }

        public boolean accessSuspended() {
            return isAccessSuspended();
        }

        public String getAccessStatusLabel() {
            return switch (getAccessStatus()) {
                case ACTIVE -> "Station Access Active";
                case PAYMENT_DUE -> "Station Payment Due";
                case SUSPENDED -> "Station Access Suspended";
            };
        }

        public String accessStatusLabel() {
            return getAccessStatusLabel();
        }

        public String getAccessBadgeClass() {
            return switch (getAccessStatus()) {
                case ACTIVE -> "border-emerald-200 bg-emerald-50 text-emerald-700";
                case PAYMENT_DUE -> "border-amber-200 bg-amber-50 text-amber-700";
                case SUSPENDED -> "border-rose-200 bg-rose-50 text-rose-700";
            };
        }

        public String accessBadgeClass() {
            return getAccessBadgeClass();
        }

        public String getStationIdsText() {
            return String.join(System.lineSeparator(), stationIds());
        }

        public String stationIdsText() {
            return getStationIdsText();
        }

        public String getStationListLabel() {
            return String.join(", ", stationIds());
        }

        public String stationListLabel() {
            return getStationListLabel();
        }
    }
}
