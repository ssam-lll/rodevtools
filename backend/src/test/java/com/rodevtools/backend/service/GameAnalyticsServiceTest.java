package com.rodevtools.backend.service;

import com.rodevtools.backend.repository.GameRepository;
import com.rodevtools.backend.repository.projection.RisingStarProjection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GameAnalyticsServiceTest {

    @Mock
    private GameRepository gameRepository;

    @InjectMocks
    private GameAnalyticsService gameAnalyticsService;

    @Test
    void getRisingStars_delegatesToRepositoryAndReturnsPage() {
        Instant since = Instant.parse("2026-01-01T00:00:00Z");
        Pageable pageable = PageRequest.of(0, 20);
        RisingStarProjection projection = mock(RisingStarProjection.class);
        Page<RisingStarProjection> expected = new PageImpl<>(List.of(projection), pageable, 1);

        when(gameRepository.findRisingStarsNative(100L, 5000L, since, "obby", pageable))
                .thenReturn(expected);

        Page<RisingStarProjection> actual = gameAnalyticsService.getRisingStars(100L, 5000L, since, "obby", pageable);

        assertThat(actual).isSameAs(expected);
        assertThat(actual.getContent()).containsExactly(projection);
        verify(gameRepository).findRisingStarsNative(100L, 5000L, since, "obby", pageable);
    }

    @Test
    void getRisingStars_handlesNullFiltersAndEmptyResult() {
        Instant since = Instant.parse("2026-01-01T00:00:00Z");
        Pageable pageable = PageRequest.of(1, 10);
        Page<RisingStarProjection> emptyPage = Page.empty(pageable);

        when(gameRepository.findRisingStarsNative(null, null, since, null, pageable))
                .thenReturn(emptyPage);

        Page<RisingStarProjection> actual = gameAnalyticsService.getRisingStars(null, null, since, null, pageable);

        assertThat(actual.isEmpty()).isTrue();
        verify(gameRepository).findRisingStarsNative(null, null, since, null, pageable);
    }
}
