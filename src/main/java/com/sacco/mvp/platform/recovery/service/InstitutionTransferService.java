package com.sacco.mvp.platform.recovery.service;

import com.sacco.mvp.platform.recovery.dto.RecoveryManifest;
import com.sacco.mvp.platform.recovery.dto.RecoveryManifest.Entry;
import com.sacco.mvp.platform.recovery.dto.RecoveryModels.Archive;
import com.sacco.mvp.platform.recovery.dto.RecoveryModels.Operation;
import com.sacco.mvp.platform.recovery.repository.RecoveryInventory;
import com.sacco.mvp.platform.recovery.repository.RecoveryTransferRepository;
import com.sacco.mvp.platform.recovery.repository.RecoveryTransferRepository.Database;
import com.sacco.mvp.service.RecoveryMediaFence;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.*;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

@Service
@RequiredArgsConstructor
public class InstitutionTransferService {
    private static final String MANIFEST="manifest.json";
    private final RecoverySettings settings;
    private final RecoveryArchiveStore storage;
    private final RecoveryInventory inventory;
    private final RecoveryTransferRepository databases;
    private final Environment environment;
    private final ObjectMapper json;

    public Archive backup(Operation job,Consumer<String> stage) throws IOException,SQLException {
        String store=RecoverySettings.identifier(settings.required("write-store"));
        String keyId=RecoverySettings.identifier(settings.required("write-key"));
        String key=job.id()+"-"+job.lease()+".enc";
        Path local=tempArchive();
        try {
            stage.accept("CAPTURING");
            var digest=RecoveryStreams.sha256();
            String version;
            var budget=new Budget(settings.limit());
            Path uploads=livePath("app.uploads.files-root","stored-uploads");
            Path institutions=livePath("app.saccos.files-root","registered-saccos");
            var logo=logo(institutions,job.institution());
            try (var source=databases.snapshot(database("source"),job.institution());
                 var file=new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(local)),digest);
                 var encrypted=RecoveryEncryption.encrypt(file,settings.key(keyId),binding(job,keyId));
                 var zip=new ZipOutputStream(encrypted)) {
                inventory.verify(source);
                version=databases.version(source);
                var entries=new ArrayList<Entry>();
                for (var relation:inventory.dataRelations(source)) {
                    String name=relation.name()+".csv";
                    var hash=RecoveryStreams.sha256();
                    zip.putNextEntry(new ZipEntry(name));
                    var output=new EntryOutput(zip,budget,hash);
                    long rows=databases.output(source,inventory.ordered(source,relation,inventory.scopedRows(source,relation)),output);
                    zip.closeEntry();
                    entries.add(new Entry(name,output.size,rows,RecoveryStreams.hex(hash)));
                }
                Map<String,Entry> expected=uploads(source);
                for (var entry:expected.values()) {
                    RecoveryMediaFence.lock(source,entry.name(),true);
                    try {
                        Entry captured=file(zip,entry.name(),verifiedPath(uploads,entry.name().substring("uploads/".length())),budget);
                        if (!entry.equals(captured)) throw new IOException("An uploaded document has changed");
                        entries.add(captured);
                    } finally {
                        RecoveryMediaFence.unlock(source,entry.name(),true);
                    }
                }
                String logoKey="logo/"+job.institution();
                RecoveryMediaFence.lock(source,logoKey,true);
                try {
                    if (logo!=null) {
                        var captured=file(zip,logo.name(),verifiedPath(institutions,logo.name().substring("institutions/".length())),budget);
                        if (!logo.equals(captured)) throw new IOException("The institution logo has changed");
                        entries.add(captured);
                    }
                    if (!Objects.equals(logo,logo(institutions,job.institution()))) throw new IOException("Institution media changed during capture");
                } finally {
                    RecoveryMediaFence.unlock(source,logoKey,true);
                }
                var manifest=new RecoveryManifest(1,job.id(),job.institution(),version,databases.system(source),
                    databases.snapshotAt(source),databases.ledger(source),entries);
                byte[] manifestBytes=json.writeValueAsBytes(manifest);
                if (manifestBytes.length>8388608) throw new IOException("Recovery file inventory is too large");
                zip.putNextEntry(new ZipEntry(MANIFEST));
                zip.write(manifestBytes);
                zip.closeEntry();
                source.commit();
            }
            if (Files.size(local)>settings.limit()+16777216) throw new IOException("Encrypted archive is too large");
            stage.accept("STORING");
            storage.put(store,key,local);
            return new Archive(store,key,RecoveryStreams.hex(digest),keyId,version);
        } finally {
            Files.deleteIfExists(local);
        }
    }

    public String restore(Operation job,Operation backup,Consumer<String> stage) throws IOException,SQLException,InterruptedException {
        String reference="recovery_"+job.lease().toString().replace("-","");
        Path local=tempArchive();
        try {
            stage.accept("VERIFYING");
            long limit=settings.limit();
            storage.get(backup.store(),backup.archive(),local,limit+16777216);
            try (var input=Files.newInputStream(local)) {
                if (!RecoveryStreams.hash(input,limit+16777216).equals(backup.checksum())) throw new IOException("Archive checksum mismatch");
            }
            var manifest=manifest(local,backup);
            if (!job.institution().equals(manifest.institution())) throw new IOException("Archive belongs to another institution");
            var maintenance=database("target");
            var destination=targetDatabase(maintenance,reference);
            Path root=recoveryRoot(reference);
            try (var admin=databases.open(maintenance)) {
                String actualTarget=databases.system(admin);
                if (!actualTarget.equals(settings.required("target.system-id")) || Objects.equals(actualTarget,manifest.sourceSystem()))
                    throw new IOException("The recovery target is not the configured isolated cluster");
                stage.accept("RESTORING");
                databases.create(admin,reference);
                restoreSchema(destination,manifest.version(),"pre-data");
                var found=load(local,backup,manifest,destination,root);
                if (!found.equals(manifest.entries())) throw new IOException("Archive entries do not match the manifest");
                restoreSchema(destination,manifest.version(),"post-data");
                stage.accept("VALIDATING");
                verify(destination,manifest,root);
                String reader=settings.optional("target.reader","");
                if (!reader.isBlank()) {
                    if (reader.equals(destination.user())) throw new IOException("Recovery reader must be distinct from the writer");
                    try (var target=databases.open(destination)) {databases.grantReader(target,reader);}
                }
                databases.restrict(admin,reference,reader);
            }
            return reference;
        } finally {
            Files.deleteIfExists(local);
        }
    }

    private RecoveryManifest manifest(Path archive,Operation backup) throws IOException {
        try (var plain=openArchive(archive,backup);var zip=new ZipInputStream(plain)) {
            var budget=new Budget(settings.limit()+16777216);
            RecoveryManifest manifest=null;
            int count=0;
            for (ZipEntry item;(item=zip.getNextEntry())!=null;) {
                if (++count>100001) throw new IOException("Archive has too many entries");
                if (item.getName().equals(MANIFEST)) {
                    if (manifest!=null) throw new IOException("Duplicate archive manifest");
                    var bytes=new ByteArrayOutputStream();
                    RecoveryStreams.copy(zip,bytes,8388608);
                    manifest=json.readValue(bytes.toByteArray(),RecoveryManifest.class);
                } else {
                    budget.use(RecoveryStreams.copy(zip,OutputStream.nullOutputStream(),budget.remaining));
                }
                zip.closeEntry();
                budget.check();
            }
            // The ZIP reader can finish at the central directory before the final authenticated frame.
            RecoveryStreams.copy(plain,OutputStream.nullOutputStream(),16777216);
            if (manifest==null || manifest.format()!=1 || !manifest.backup().equals(backup.id()) ||
                !manifest.version().equals(backup.schemaVersion()) || !manifest.institution().equals(backup.institution())
                || !manifest.sourceSystem().matches("[0-9]{1,30}")) throw new IOException("Archive manifest mismatch");
            return manifest;
        }
    }

    private List<Entry> load(Path archive,Operation backup,RecoveryManifest manifest,Database destination,Path root)
        throws IOException,SQLException {
        var results=new ArrayList<Entry>();
        var budget=new Budget(settings.limit());
        try (var connection=databases.open(destination);var plain=openArchive(archive,backup);var zip=new ZipInputStream(plain)) {
            connection.setAutoCommit(false);
            databases.configure(connection);
            inventory.verify(connection);
            for (var relation:inventory.dataRelations(connection)) {
                var item=zip.getNextEntry();
                String name=relation.name()+".csv";
                if (item==null || !item.getName().equals(name)) throw new IOException("Archive table mismatch");
                var input=new EntryInput(zip,budget);
                long rows=databases.input(connection,relation,input);
                results.add(new Entry(name,input.size,rows,RecoveryStreams.hex(input.getMessageDigest())));
                zip.closeEntry();
            }
            var files=uploads(connection,manifest.institution());
            var seen=new HashSet<String>();
            boolean reachedManifest=false;
            boolean hasLogo=false;
            for (ZipEntry item;(item=zip.getNextEntry())!=null;) {
                String name=item.getName();
                if (name.equals(MANIFEST)) {
                    reachedManifest=true;
                    RecoveryStreams.copy(zip,OutputStream.nullOutputStream(),8388608);
                    break;
                }
                boolean isLogo=isLogo(name,manifest.institution());
                if ((!isLogo && !files.containsKey(name)) || (isLogo && hasLogo) || !seen.add(name))
                    throw new IOException("Unexpected archive file");
                hasLogo|=isLogo;
                EntryInput input=new EntryInput(zip,budget);
                Path path=newFile(root,name);
                try (var out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)) {
                    RecoveryStreams.copy(input,out,budget.remaining);
                }
                Entry restored=new Entry(name,input.size,-1,RecoveryStreams.hex(input.getMessageDigest()));
                if (!isLogo && !restored.equals(files.get(name))) throw new IOException("Restored upload disagrees with its database record");
                results.add(restored);
                zip.closeEntry();
            }
            if (!reachedManifest || !seen.containsAll(files.keySet()) || zip.getNextEntry()!=null) throw new IOException("Archive files are incomplete");
            RecoveryStreams.copy(plain,OutputStream.nullOutputStream(),16777216);
            connection.commit();
        }
        return results;
    }

    private void verify(Database destination,RecoveryManifest manifest,Path root) throws IOException,SQLException {
        var expected=new LinkedHashMap<String,Entry>();
        for (var entry:manifest.entries()) {
            if (expected.put(entry.name(),entry)!=null) throw new IOException("Duplicate recovery file");
        }
        try (var restored=databases.snapshot(destination,manifest.institution())) {
            inventory.verify(restored);
            for (var relation:inventory.dataRelations(restored)) {
                var entry=expected.remove(relation.name()+".csv");
                var digest=RecoveryStreams.sha256();
                var stream=new EntryOutput(OutputStream.nullOutputStream(),new Budget(settings.limit()),digest);
                String all="select "+relation.columnList()+" from "+relation.name();
                long count=databases.output(restored,inventory.ordered(restored,relation,all),stream);
                if (entry==null || entry.rows()!=count || stream.size!=entry.bytes() || !RecoveryStreams.hex(digest).equals(entry.checksum()))
                    throw new IOException("Restored table does not match");
            }
            if (!manifest.ledger().equals(databases.ledger(restored)) || !manifest.ledger().endsWith("/0"))
                throw new IOException("Restored journal balances do not agree");
        }
        for (Entry entry:expected.values()) {
            Path file=verifiedPath(root,entry.name());
            try (var input=Files.newInputStream(file)) {
                if (Files.size(file)!=entry.bytes() || !RecoveryStreams.hash(input,settings.limit()).equals(entry.checksum()))
                    throw new IOException("Restored document does not match");
            }
        }
    }

    private Map<String,Entry> uploads(Connection connection,String institution) throws SQLException,IOException {
        databases.scope(connection,institution);
        return uploads(connection);
    }

    private Map<String,Entry> uploads(Connection connection) throws SQLException,IOException {
        var files=new LinkedHashMap<String,Entry>();
        try (var statement=connection.createStatement();var rows=statement.executeQuery(inventory.uploads())) {
            while (rows.next()) {
                String name="uploads/"+rows.getString(1);
                validatePath(name);
                long size=rows.getLong(3);
                String hash=rows.getString(2);
                if (size<0 || size>settings.limit() || hash==null || !hash.matches("[a-f0-9]{64}") || files.size()>=99000
                    || files.put(name,new Entry(name,size,-1,hash))!=null) throw new IOException("Invalid stored document inventory");
            }
        }
        return files;
    }

    private Entry logo(Path institutions,String institution) throws IOException {
        for (String extension:List.of("png","jpeg","jpg")) {
            String name=logoDirectory(institution)+"/logo."+extension;
            String suffix=name.substring("institutions/".length());
            if (!Files.exists(institutions.resolve(suffix),LinkOption.NOFOLLOW_LINKS)) continue;
            Path file=verifiedPath(institutions,suffix);
            try (var input=Files.newInputStream(file)) {
                return new Entry(name,Files.size(file),-1,RecoveryStreams.hash(input,5242880));
            }
        }
        return null;
    }

    private static boolean isLogo(String name,String institution) {
        String directory=logoDirectory(institution)+"/";
        return name.startsWith(directory) && name.substring(directory.length()).matches("logo\\.(png|jpg|jpeg)");
    }

    private static String logoDirectory(String institution) {
        String key=institution.trim().replaceAll("[^A-Za-z0-9._-]","_");
        if (key.isBlank() || key.equals(".") || key.equals("..")) throw new IllegalArgumentException("Invalid institution storage ID");
        return "institutions/"+key+"/images";
    }

    private static Entry file(ZipOutputStream zip,String name,Path path,Budget budget) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        var digest=RecoveryStreams.sha256();
        var output=new EntryOutput(zip,budget,digest);
        try (var input=Files.newInputStream(path)) {RecoveryStreams.copy(input,output,budget.remaining);}
        zip.closeEntry();
        return new Entry(name,output.size,-1,RecoveryStreams.hex(digest));
    }

    private void restoreSchema(Database target,String version,String section) throws IOException,InterruptedException {
        if (!version.matches("[0-9]+(\\.[0-9]+)*")) throw new IOException("Invalid schema version");
        Path file=verifiedPath(settings.path("schema-root"),version+".dump");
        Path binary=settings.path("pg-restore");
        var pg=org.postgresql.Driver.parseURL(target.url(),target.properties());
        ProcessBuilder process=new ProcessBuilder(binary.toString(),"--section="+section,"--schema-only","--single-transaction",
            "--exit-on-error","--no-owner","--no-acl","--no-publications","--no-subscriptions","--no-password",
            "--dbname="+pg.getProperty("PGDBNAME"),file.toString());
        process.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        var env=process.environment();
        env.clear();
        if (System.getenv("SystemRoot")!=null) env.put("SystemRoot",System.getenv("SystemRoot"));
        env.put("PGHOST",pg.getProperty("PGHOST"));
        env.put("PGPORT",pg.getProperty("PGPORT"));
        env.put("PGUSER",target.user());
        env.put("PGPASSWORD",target.password());
        env.put("PGSSLMODE",pg.getProperty("sslmode","verify-full"));
        var running=process.start();
        try {
            if (!running.waitFor(90,TimeUnit.SECONDS) || running.exitValue()!=0) throw new IOException("Trusted recovery schema could not be loaded");
        } finally {
            if (running.isAlive()) running.destroyForcibly();
        }
    }

    private Database database(String name) {
        return new Database(settings.required(name+".url"),settings.required(name+".user"),settings.optional(name+".password",""));
    }

    private static Database targetDatabase(Database target,String name) throws IOException {
        if (!target.url().matches("jdbc:postgresql://(\\[[0-9a-fA-F:]+]|[a-zA-Z0-9.-]+):[0-9]+/[a-zA-Z0-9_]+(?:\\?sslmode=(verify-full|verify-ca|require|disable))?"))
            throw new IOException("Recovery target must name one dedicated PostgreSQL server");
        String url=target.url().replaceFirst("/[a-zA-Z0-9_]+(?=\\?|$)","/"+name);
        return new Database(url,target.user(),target.password());
    }

    private Path livePath(String property,String fallback) {
        return Path.of(environment.getProperty(property,fallback)).toAbsolutePath().normalize();
    }

    private Path recoveryRoot(String reference) throws IOException {
        Path parent=settings.path("target.files-root").toRealPath();
        for (String[] folder:List.of(new String[]{"app.uploads.files-root","stored-uploads"},new String[]{"app.saccos.files-root","registered-saccos"})) {
            Path active=livePath(folder[0],folder[1]);
            if (Files.exists(active)) active=active.toRealPath();
            if (parent.startsWith(active)||active.startsWith(parent)) throw new IOException("Recovery files must be isolated from live storage");
        }
        return Files.createDirectory(parent.resolve(reference));
    }

    private Path tempArchive() throws IOException {
        Path root=settings.path("work-root").toRealPath();
        return Files.createTempFile(root,"institution-recovery-",".enc");
    }

    private InputStream openArchive(Path encrypted,Operation backup) throws IOException {
        InputStream stream=new BufferedInputStream(Files.newInputStream(encrypted));
        try {return RecoveryEncryption.decrypt(stream,settings.key(backup.keyId()),binding(backup,backup.keyId()));}
        catch (IOException | RuntimeException failure) {stream.close();throw failure;}
    }

    private static String binding(Operation backup,String keyId) {
        return backup.id()+"/"+backup.institution()+"/"+keyId;
    }

    private static Path newFile(Path root,String name) throws IOException {
        validatePath(name);
        Path path=root.resolve(name);
        Files.createDirectories(path.getParent());
        if (!path.getParent().toRealPath().startsWith(root)) throw new IOException("Invalid recovery file path");
        return path;
    }

    private static Path verifiedPath(Path root,String name) throws IOException {
        validatePath(name);
        Path actualRoot=root.toRealPath(), file=actualRoot.resolve(name).toRealPath();
        if (!file.startsWith(actualRoot) || !Files.isRegularFile(file)) throw new IOException("Invalid recovery file path");
        return file;
    }

    private static void validatePath(String name) throws IOException {
        if (name.length()>1024 || !name.matches("[a-zA-Z0-9._-]+(?:/[a-zA-Z0-9._-]+)*") ||
            Arrays.stream(name.split("/")).anyMatch(part->part.equals(".")||part.equals("..")))
            throw new IOException("Invalid archive path");
    }

    private static final class Budget {
        private final Instant deadline=Instant.now().plusSeconds(780);
        private long remaining;
        private Budget(long limit) {remaining=limit;}
        private void use(long bytes) throws IOException {
            remaining-=bytes;
            check();
        }
        private void check() throws IOException {
            if (remaining<0 || Instant.now().isAfter(deadline)) throw new IOException("Recovery work limit exceeded");
        }
    }

    private static final class EntryOutput extends DigestOutputStream {
        private final Budget budget;
        private long size;
        private EntryOutput(OutputStream out,Budget budget,java.security.MessageDigest digest) {
            super(out,digest);this.budget=budget;
        }
        @Override public void write(int b) throws IOException {budget.use(1);size++;super.write(b);}
        @Override public void write(byte[] b,int off,int len) throws IOException {
            budget.use(len);size+=len;super.write(b,off,len);
        }
    }

    private static final class EntryInput extends DigestInputStream {
        private final Budget budget;
        private long size;
        private EntryInput(InputStream in,Budget budget) {super(in,RecoveryStreams.sha256());this.budget=budget;}
        @Override public int read() throws IOException {
            int value=super.read();if (value!=-1) {budget.use(1);size++;}return value;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
            int count=super.read(b,off,len);if (count>0) {budget.use(count);size+=count;}return count;
        }
    }
}
