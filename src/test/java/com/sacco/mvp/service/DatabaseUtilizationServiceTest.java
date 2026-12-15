package com.sacco.mvp.service;

import com.sacco.mvp.monitoring.repository.DatabaseUtilizationRepository;
import com.sacco.mvp.monitoring.repository.DatabaseUtilizationRepository.Sample;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DatabaseUtilizationServiceTest {
    private final DatabaseUtilizationRepository repository = mock(DatabaseUtilizationRepository.class);
    private final DatabaseUtilizationService service = new DatabaseUtilizationService(repository);

    @Test
    void requestsNeverStartAScanEvenWhenAnotherInstanceIsSampling() {
        assertThat(service.snapshot().pending()).isTrue();
        assertThat(service.snapshot().latest()).isNull();
        verifyNoInteractions(repository);

        when(repository.trySample(SchedulerLockService.DATABASE_UTILIZATION)).thenReturn(Optional.empty());
        service.sampleNow();
        assertThat(service.snapshot().pending()).isTrue();
        assertThat(service.snapshot().history()).isEmpty();
        verify(repository).trySample(SchedulerLockService.DATABASE_UTILIZATION);
    }

    @Test
    void samplingRecoversFromFailureAndKeepsOnlyTheLast24Readings() {
        when(repository.trySample(SchedulerLockService.DATABASE_UTILIZATION))
            .thenThrow(new DataAccessResourceFailureException("offline"))
            .thenReturn(Optional.of(new Sample(100.25, 3, 20)));
        service.sampleNow();
        assertThat(service.snapshot().pending()).isFalse();
        assertThat(service.snapshot().latest()).isNull();

        for (int i = 0; i < 25; i++) service.sampleNow();
        var view = service.snapshot();
        assertThat(view.pending()).isFalse();
        assertThat(view.latest().sizeMb()).isEqualTo(100.25);
        assertThat(view.latest().utilizationPercent()).isEqualTo(15);
        assertThat(view.history()).hasSize(24);
        verify(repository, times(26)).trySample(SchedulerLockService.DATABASE_UTILIZATION);
    }
}
