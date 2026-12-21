package com.rodevtools.backend.service;

import com.rodevtools.backend.repository.GameSnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SnapshotConsolidationServiceTest {

    @Mock
    private GameSnapshotRepository gameSnapshotRepository;

    @InjectMocks
    private SnapshotConsolidationService snapshotConsolidationService;

    @Test
    void consolidateAndPurge_returnsEarlyWhenNoSnapshotsBeforeCutoff() {
        when(gameSnapshotRepository.countBySnapshotTimestampBefore(any(Instant.class))).thenReturn(0L);

        SnapshotConsolidationService.ConsolidationResult result = snapshotConsolidationService.consolidateAndPurge(7);

        assertThat(result.getRetentionDays()).isEqualTo(7);
        assertThat(result.getCutoffTimestamp()).isNotNull();
        assertThat(result.getSnapshotsFoundBeforeCutoff()).isZero();
        assertThat(result.getDailyRecordsUpserted()).isZero();
        assertThat(result.getSnapshotsDeleted()).isZero();
        assertThat(result.getDurationMs()).isGreaterThanOrEqualTo(0L);

        verify(gameSnapshotRepository, never()).consolidateSnapshotsBefore(any(Instant.class));
        verify(gameSnapshotRepository, never()).deleteSnapshotsBefore(any(Instant.class));
    }

    @Test
    void consolidateAndPurge_rollsUpThenDeletesUsingSameCutoff() {
        when(gameSnapshotRepository.countBySnapshotTimestampBefore(any(Instant.class))).thenReturn(120L);
        when(gameSnapshotRepository.consolidateSnapshotsBefore(any(Instant.class))).thenReturn(15);
        when(gameSnapshotRepository.deleteSnapshotsBefore(any(Instant.class))).thenReturn(120);

        Instant before = Instant.now().minus(10, ChronoUnit.DAYS).minusSeconds(2);
        SnapshotConsolidationService.ConsolidationResult result = snapshotConsolidationService.consolidateAndPurge(10);
        Instant after = Instant.now().minus(10, ChronoUnit.DAYS).plusSeconds(2);

        assertThat(result.getRetentionDays()).isEqualTo(10);
        assertThat(result.getCutoffTimestamp()).isBetween(before, after);
        assertThat(result.getSnapshotsFoundBeforeCutoff()).isEqualTo(120L);
        assertThat(result.getDailyRecordsUpserted()).isEqualTo(15);
        assertThat(result.getSnapshotsDeleted()).isEqualTo(120);
        assertThat(result.getDurationMs()).isGreaterThanOrEqualTo(0L);

        ArgumentCaptor<Instant> countCutoff = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> upsertCutoff = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> deleteCutoff = ArgumentCaptor.forClass(Instant.class);

        InOrder order = inOrder(gameSnapshotRepository);
        order.verify(gameSnapshotRepository).countBySnapshotTimestampBefore(countCutoff.capture());
        order.verify(gameSnapshotRepository).consolidateSnapshotsBefore(upsertCutoff.capture());
        order.verify(gameSnapshotRepository).deleteSnapshotsBefore(deleteCutoff.capture());

        assertThat(upsertCutoff.getValue()).isEqualTo(countCutoff.getValue());
        assertThat(deleteCutoff.getValue()).isEqualTo(countCutoff.getValue());
    }

    @Test
    void consolidateAndPurge_defaultUsesFourteenDays() {
        when(gameSnapshotRepository.countBySnapshotTimestampBefore(any(Instant.class))).thenReturn(0L);

        Instant expectedMin = Instant.now().minus(SnapshotConsolidationService.DEFAULT_RETENTION_DAYS, ChronoUnit.DAYS).minusSeconds(2);
        SnapshotConsolidationService.ConsolidationResult result = snapshotConsolidationService.consolidateAndPurge();
        Instant expectedMax = Instant.now().minus(SnapshotConsolidationService.DEFAULT_RETENTION_DAYS, ChronoUnit.DAYS).plusSeconds(2);

        assertThat(result.getRetentionDays()).isEqualTo(14);
        assertThat(result.getCutoffTimestamp()).isBetween(expectedMin, expectedMax);
    }
}
