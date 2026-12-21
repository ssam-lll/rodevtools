package com.rodevtools.backend.service;

import com.rodevtools.backend.dto.GameResponseDto;
import com.rodevtools.backend.dto.MarketSummaryDto;
import com.rodevtools.backend.dto.RobloxGameDataDto;
import com.rodevtools.backend.dto.XRayDetailsDto;
import com.rodevtools.backend.exception.ResourceNotFoundException;
import com.rodevtools.backend.model.Game;
import com.rodevtools.backend.model.GameSnapshot;
import com.rodevtools.backend.repository.GameRepository;
import com.rodevtools.backend.repository.GameSnapshotRepository;
import com.rodevtools.backend.repository.projection.DailyAnalyticsProjection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GameServiceTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private GameSnapshotRepository gameSnapshotRepository;

    @Mock
    private RobloxApiService robloxApiService;

    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private GameService gameService;

    private Game createGame(Long universeId, Long rootPlaceId, String name, Long playing, Long visits, Double rating) {
        Game game = new Game();
        game.setUniverseId(universeId);
        game.setRootPlaceId(rootPlaceId);
        game.setGameName(name);
        game.setCreatorName("Creator");
        game.setPlaying(playing);
        game.setVisits(visits);
        game.setRating(rating);
        game.setCategory("Action");
        return game;
    }

    private RobloxGameDataDto createDto(Long universeId, Long likes, Long dislikes) {
        return new RobloxGameDataDto(
                universeId, universeId * 10, "Game " + universeId, "Desc",
                1000L, 50L, likes, dislikes, "Dev", 7L,
                LocalDateTime.of(2024, 1, 1, 0, 0),
                LocalDateTime.of(2025, 1, 1, 0, 0)
        );
    }

    private void stubTransactionTemplate() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            TransactionCallback<Object> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
    }

    @Test
    void findAllPaginated_routesToCorrectRepositoryMethodAndTrims() {
        Pageable pageable = PageRequest.of(0, 10);
        Page<Game> page = new PageImpl<>(List.of());

        when(gameRepository.findByGameNameContainingIgnoreCaseAndCategory("obby", "Adventure", pageable)).thenReturn(page);
        when(gameRepository.findByGameNameContainingIgnoreCase("obby", pageable)).thenReturn(page);
        when(gameRepository.findByCategory("Adventure", pageable)).thenReturn(page);
        when(gameRepository.findAll(pageable)).thenReturn(page);

        gameService.findAllPaginated(pageable, "  obby ", " Adventure ");
        gameService.findAllPaginated(pageable, "  obby ", "   ");
        gameService.findAllPaginated(pageable, null, " Adventure ");
        gameService.findAllPaginated(pageable, " ", null);

        verify(gameRepository).findByGameNameContainingIgnoreCaseAndCategory("obby", "Adventure", pageable);
        verify(gameRepository).findByGameNameContainingIgnoreCase("obby", pageable);
        verify(gameRepository).findByCategory("Adventure", pageable);
        verify(gameRepository).findAll(pageable);
    }

    @Test
    void getGamesToSync_usesPageRequestZeroWithLimit() {
        Instant cutoff = Instant.now();
        when(gameRepository.findGamesToSync(cutoff, PageRequest.of(0, 25))).thenReturn(List.of(1L, 2L));

        List<Long> ids = gameService.getGamesToSync(cutoff, 25);

        assertThat(ids).containsExactly(1L, 2L);
    }

    @Test
    void calculateMonthlyRevenue_handlesNullAndValues() {
        assertThat(gameService.calculateMonthlyRevenue(null)).isZero();
        assertThat(gameService.calculateMonthlyRevenue(0L)).isZero();
        assertThat(gameService.calculateMonthlyRevenue(100L)).isEqualTo(13500.0);
    }

    @Test
    void toGameResponseDto_handlesNullAndMapsFields() {
        assertThat(gameService.toGameResponseDto(null)).isNull();

        Game game = createGame(1L, 2L, "My Game", 10L, 500L, 88.5);
        GameResponseDto dto = gameService.toGameResponseDto(game);

        assertThat(dto.getUniverseId()).isEqualTo(1L);
        assertThat(dto.getRootPlaceId()).isEqualTo(2L);
        assertThat(dto.getName()).isEqualTo("My Game");
        assertThat(dto.getCreator()).isEqualTo("Creator");
        assertThat(dto.getActivePlayers()).isEqualTo(10L);
        assertThat(dto.getVisits()).isEqualTo(500L);
        assertThat(dto.getHealthScore()).isEqualTo(88.5);
        assertThat(dto.getCategory()).isEqualTo("Action");
        assertThat(dto.getMonthlyRevenue()).isEqualTo(1350.0);
    }

    @Test
    void getXRayDetails_calculatesDailyVisitsGapsAndRevenues() {
        Game game = createGame(10L, 20L, "XRay Game", 100L, 5000L, 90.0);

        DailyAnalyticsProjection d1 = projection(LocalDate.of(2026, 3, 1), 100L, 1000L);
        DailyAnalyticsProjection d2 = projection(LocalDate.of(2026, 3, 3), 200L, 1400L); // gap 2 days -> 200/day
        DailyAnalyticsProjection d3 = projection(LocalDate.of(2026, 3, 4), null, 1300L); // drop -> 0, null ccu -> 0

        when(gameSnapshotRepository.getDailyAnalytics(10L)).thenReturn(List.of(d1, d2, d3));

        XRayDetailsDto xray = gameService.getXRayDetails(game);

        assertThat(xray.getMonthlyRevenue()).isEqualTo(13500.0);
        assertThat(xray.getDailyMetrics()).hasSize(3);

        assertThat(xray.getDailyMetrics().get(0)).isEqualTo(new XRayDetailsDto.DailyMetricDto("3-1", 100L, 0L, 15.0));
        assertThat(xray.getDailyMetrics().get(1)).isEqualTo(new XRayDetailsDto.DailyMetricDto("3-3", 200L, 200L, 30.0));
        assertThat(xray.getDailyMetrics().get(2)).isEqualTo(new XRayDetailsDto.DailyMetricDto("3-4", 0L, 0L, 0.0));
    }

    @Test
    void syncGameOnDemand_usesCacheWhenWithinCooldownAndValidTitle() {
        Game existing = createGame(10L, 20L, "Fresh Game", 50L, 1000L, 90.0);
        existing.setLastSyncedAt(Instant.now().minusSeconds(60));

        when(gameRepository.findById(10L)).thenReturn(Optional.of(existing));
        when(gameSnapshotRepository.getDailyAnalytics(10L)).thenReturn(List.of());

        XRayDetailsDto result = gameService.syncGameOnDemand(10L);

        assertThat(result.getName()).isEqualTo("Fresh Game");
        verifyNoInteractions(robloxApiService);
    }

    @Test
    void syncGameOnDemand_resyncsWhenTitleUnavailableOrCooldownExpired() {
        Game unavailable = createGame(10L, 20L, "[TITLE UNAVAILABLE]", 50L, 1000L, 90.0);
        unavailable.setLastSyncedAt(Instant.now().minusSeconds(30));

        when(gameRepository.findById(10L)).thenReturn(Optional.of(unavailable));
        when(robloxApiService.fetchGameByUniverseId(10L)).thenReturn(Optional.of(createDto(10L, 80L, 20L)));
        stubTransactionTemplate();
        when(gameSnapshotRepository.getDailyAnalytics(10L)).thenReturn(List.of());

        XRayDetailsDto result = gameService.syncGameOnDemand(10L);

        assertThat(result.getName()).isEqualTo("Game 10");
        verify(robloxApiService).fetchGameByUniverseId(10L);
    }

    @Test
    void syncGameOnDemand_throwsWhenSyncReturnsNull() {
        when(gameRepository.findById(99L)).thenReturn(Optional.empty());
        when(robloxApiService.fetchGameByUniverseId(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> gameService.syncGameOnDemand(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("99");
    }

    @Test
    void exportXRayToCsv_formatsAndEscapesMetrics() {
        Game game = createGame(10L, 20L, "Game, \"One\"", 100L, 5000L, 90.0);
        DailyAnalyticsProjection d1 = projection(LocalDate.of(2026, 3, 5), 200L, 1000L);

        when(gameRepository.findByRootPlaceId(10L)).thenReturn(Optional.of(game));
        when(gameSnapshotRepository.getDailyAnalytics(10L)).thenReturn(List.of(d1));

        String csv = gameService.exportXRayToCsv("10");

        assertThat(csv).isEqualTo(
                "universeId,gameName,day,averageCcu,dailyVisits,estimatedDailyRevenueUsd\r\n" +
                "10,\"Game, \"\"One\"\"\",3-5,200,0,30.0\r\n"
        );
    }

    @Test
    void exportXRayToCsv_throwsWhenGameNotFound() {
        when(gameRepository.findFirstByGameNameContainingIgnoreCaseOrderByPlayingDesc("unknown"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> gameService.exportXRayToCsv("unknown"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("unknown");
    }

    @Test
    void getMarketSummary_aggregatesRoundsAndHandlesNulls() {
        when(gameRepository.count()).thenReturn(5L);
        when(gameRepository.sumPlaying()).thenReturn(1000L);
        when(gameRepository.sumVisits()).thenReturn(50000L);
        when(gameRepository.avgRating()).thenReturn(87.656);

        MarketSummaryDto summary = gameService.getMarketSummary();

        assertThat(summary.totalTrackedGames()).isEqualTo(5L);
        assertThat(summary.totalActivePlayers()).isEqualTo(1000L);
        assertThat(summary.totalVisits()).isEqualTo(50000L);
        assertThat(summary.averageRating()).isEqualTo(87.66);
        assertThat(summary.estimatedMarketMonthlyRevenueUsd()).isEqualTo(135000.0);

        when(gameRepository.count()).thenReturn(0L);
        when(gameRepository.sumPlaying()).thenReturn(null);
        when(gameRepository.sumVisits()).thenReturn(null);
        when(gameRepository.avgRating()).thenReturn(null);

        MarketSummaryDto empty = gameService.getMarketSummary();

        assertThat(empty.totalActivePlayers()).isZero();
        assertThat(empty.totalVisits()).isZero();
        assertThat(empty.averageRating()).isZero();
        assertThat(empty.estimatedMarketMonthlyRevenueUsd()).isZero();
    }

    @Test
    void resolveGame_handlesBlankUrlNumericAndNameQueries() {
        assertThat(gameService.resolveGame(null)).isEmpty();
        assertThat(gameService.resolveGame("   ")).isEmpty();

        Game urlGame = createGame(100L, 200L, "URL Game", 10L, 50L, 90.0);
        when(gameRepository.findByRootPlaceId(200L)).thenReturn(Optional.of(urlGame));
        assertThat(gameService.resolveGame("https://www.roblox.com/games/200/my-game")).contains(urlGame);

        Game apiGame = createGame(300L, 400L, "API Game", 10L, 50L, 90.0);
        when(gameRepository.findByRootPlaceId(400L)).thenReturn(Optional.empty());
        when(robloxApiService.resolvePlaceIdToUniverseId(400L)).thenReturn(Optional.of(300L));
        when(gameRepository.findById(300L)).thenReturn(Optional.of(apiGame));
        assertThat(gameService.resolveGame("https://example.com?placeId=400")).contains(apiGame);

        Game byUniverse = createGame(500L, 600L, "Universe Game", 10L, 50L, 90.0);
        when(gameRepository.findByRootPlaceId(500L)).thenReturn(Optional.empty());
        when(gameRepository.findById(500L)).thenReturn(Optional.of(byUniverse));
        assertThat(gameService.resolveGame("500")).contains(byUniverse);

        Game byName = createGame(700L, 800L, "Simulator", 10L, 50L, 90.0);
        when(gameRepository.findFirstByGameNameContainingIgnoreCaseOrderByPlayingDesc("Simulator"))
                .thenReturn(Optional.of(byName));
        assertThat(gameService.resolveGame("Simulator")).contains(byName);
    }

    @Test
    void syncGame_returnsNullWhenApiEmptyAndPersistsWhenPresent() {
        when(robloxApiService.fetchGameByUniverseId(1L)).thenReturn(Optional.empty());
        assertThat(gameService.syncGame(1L)).isNull();
        verifyNoInteractions(transactionTemplate);

        RobloxGameDataDto dto = createDto(2L, 75L, 25L);
        when(robloxApiService.fetchGameByUniverseId(2L)).thenReturn(Optional.of(dto));
        stubTransactionTemplate();

        Game saved = gameService.syncGame(2L);

        assertThat(saved).isNotNull();
        assertThat(saved.getUniverseId()).isEqualTo(2L);
        assertThat(saved.getRating()).isEqualTo(75.0);
        verify(gameRepository).save(any(Game.class));
        verify(gameSnapshotRepository).save(any(GameSnapshot.class));
    }

    @Test
    void persistGameData_handlesZeroVotes() {
        when(gameRepository.findById(5L)).thenReturn(Optional.empty());

        Game saved = gameService.persistGameData(createDto(5L, 0L, 0L));

        assertThat(saved.getRating()).isZero();
        assertThat(saved.getLastSyncedAt()).isNotNull();
        verify(gameRepository).save(saved);
        verify(gameSnapshotRepository).save(any(GameSnapshot.class));
    }

    @Test
    void syncGames_batchesByHundredAndSkipsEmptyResults() {
        assertThat(gameService.syncGames(null)).isEmpty();
        assertThat(gameService.syncGames(List.of())).isEmpty();

        List<Long> ids = LongStream.rangeClosed(1, 101).boxed().toList();
        when(robloxApiService.fetchGamesBatch(anyList()))
                .thenReturn(List.of())
                .thenReturn(List.of(createDto(101L, 10L, 10L)));
        stubTransactionTemplate();
        when(gameRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<Game> result = gameService.syncGames(ids);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getUniverseId()).isEqualTo(101L);
        assertThat(result.get(0).getRating()).isEqualTo(50.0);
        verify(robloxApiService, times(2)).fetchGamesBatch(anyList());
        verify(transactionTemplate, times(1)).execute(any());
    }

    @Test
    void persistGamesBatch_updatesExistingAndCreatesNewWithSnapshots() {
        Game existing = createGame(1L, 10L, "Old Name", 1L, 1L, 1.0);
        when(gameRepository.findAllById(List.of(1L, 2L))).thenReturn(List.of(existing));
        when(gameRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<Game> saved = gameService.persistGamesBatch(List.of(
                createDto(1L, 90L, 10L),
                createDto(2L, 0L, 0L)
        ));

        assertThat(saved).hasSize(2);
        assertThat(existing.getGameName()).isEqualTo("Game 1");
        assertThat(existing.getRating()).isEqualTo(90.0);
        assertThat(saved.get(1).getRating()).isZero();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<GameSnapshot>> snapshotCaptor = ArgumentCaptor.forClass(List.class);
        verify(gameSnapshotRepository).saveAll(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue()).hasSize(2);
    }

    private DailyAnalyticsProjection projection(LocalDate date, Long avgPlaying, Long maxVisits) {
        return new DailyAnalyticsProjection() {
            @Override
            public LocalDate getDate() {
                return date;
            }

            @Override
            public Long getAveragePlaying() {
                return avgPlaying;
            }

            @Override
            public Long getMaxVisits() {
                return maxVisits;
            }
        };
    }
}
