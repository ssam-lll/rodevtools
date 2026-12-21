package com.rodevtools.backend.service;

import com.rodevtools.backend.dto.GameResponseDto;
import com.rodevtools.backend.exception.ResourceNotFoundException;
import com.rodevtools.backend.model.Game;
import com.rodevtools.backend.model.User;
import com.rodevtools.backend.model.UserRadar;
import com.rodevtools.backend.repository.UserRadarRepository;
import com.rodevtools.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserRadarServiceTest {

    @Mock
    private UserRadarRepository userRadarRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private GameService gameService;

    @InjectMocks
    private UserRadarService userRadarService;

    @Test
    void getRadarGames_mapsEntriesToDtos() {
        UUID userId = UUID.randomUUID();
        Game game = new Game();
        game.setUniverseId(101L);
        UserRadar radar = new UserRadar();
        radar.setGame(game);

        GameResponseDto dto = new GameResponseDto(101L, 202L, "Test", "Dev", 10L, 100L, 95.0, "Action", 1350.0);
        when(userRadarRepository.findByUserId(userId)).thenReturn(List.of(radar));
        when(gameService.toGameResponseDto(game)).thenReturn(dto);

        List<GameResponseDto> result = userRadarService.getRadarGames(userId);

        assertThat(result).containsExactly(dto);
    }

    @Test
    void addToRadar_returnsAlreadyTrackedWhenDuplicate() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.existsByUserIdAndGameUniverseId(userId, 101L)).thenReturn(true);

        String message = userRadarService.addToRadar(userId, 101L);

        assertThat(message).isEqualTo("Game already tracked in radar");
        verifyNoInteractions(userRepository, gameService);
        verify(userRadarRepository, never()).save(any());
    }

    @Test
    void addToRadar_throwsWhenUserNotFound() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.existsByUserIdAndGameUniverseId(userId, 101L)).thenReturn(false);
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userRadarService.addToRadar(userId, 101L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User not found");

        verify(userRadarRepository, never()).save(any());
    }

    @Test
    void addToRadar_usesExistingGameWithoutSyncing() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        Game game = new Game();
        game.setUniverseId(101L);

        when(userRadarRepository.existsByUserIdAndGameUniverseId(userId, 101L)).thenReturn(false);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(gameService.findById(101L)).thenReturn(Optional.of(game));

        String message = userRadarService.addToRadar(userId, 101L);

        assertThat(message).isEqualTo("Game added to radar");
        verify(gameService, never()).syncGame(any());

        ArgumentCaptor<UserRadar> captor = ArgumentCaptor.forClass(UserRadar.class);
        verify(userRadarRepository).save(captor.capture());
        assertThat(captor.getValue().getUser()).isSameAs(user);
        assertThat(captor.getValue().getGame()).isSameAs(game);
    }

    @Test
    void addToRadar_syncsGameWhenMissingLocally() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        Game synced = new Game();
        synced.setUniverseId(555L);

        when(userRadarRepository.existsByUserIdAndGameUniverseId(userId, 555L)).thenReturn(false);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(gameService.findById(555L)).thenReturn(Optional.empty());
        when(gameService.syncGame(555L)).thenReturn(synced);

        String message = userRadarService.addToRadar(userId, 555L);

        assertThat(message).isEqualTo("Game added to radar");
        verify(gameService).syncGame(555L);
        verify(userRadarRepository).save(any(UserRadar.class));
    }

    @Test
    void addToRadar_throwsWhenGameCannotBeFoundOrSynced() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);

        when(userRadarRepository.existsByUserIdAndGameUniverseId(userId, 999L)).thenReturn(false);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(gameService.findById(999L)).thenReturn(Optional.empty());
        when(gameService.syncGame(999L)).thenReturn(null);

        assertThatThrownBy(() -> userRadarService.addToRadar(userId, 999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("999");

        verify(userRadarRepository, never()).save(any());
    }

    @Test
    void removeFromRadar_succeedsWhenDeleted() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.deleteByUserIdAndGameUniverseId(userId, 101L)).thenReturn(1L);

        userRadarService.removeFromRadar(userId, 101L);

        verify(userRadarRepository).deleteByUserIdAndGameUniverseId(userId, 101L);
    }

    @Test
    void removeFromRadar_throwsWhenNotOwnedOrMissing() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.deleteByUserIdAndGameUniverseId(userId, 101L)).thenReturn(0L);

        assertThatThrownBy(() -> userRadarService.removeFromRadar(userId, 101L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("101");
    }

    @Test
    void removeBatchFromRadar_delegatesScopedByUserId() {
        UUID userId = UUID.randomUUID();
        List<Long> ids = List.of(1L, 2L, 3L);
        when(userRadarRepository.deleteByUserIdAndGameUniverseIdIn(userId, ids)).thenReturn(2L);

        long deleted = userRadarService.removeBatchFromRadar(userId, ids);

        assertThat(deleted).isEqualTo(2L);
        verify(userRadarRepository).deleteByUserIdAndGameUniverseIdIn(userId, ids);
    }

    @Test
    void clearRadar_delegatesScopedByUserId() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.deleteByUserId(userId)).thenReturn(5L);

        long deleted = userRadarService.clearRadar(userId);

        assertThat(deleted).isEqualTo(5L);
        verify(userRadarRepository).deleteByUserId(userId);
    }

    @Test
    void exportRadarToCsv_escapesSpecialCharactersAndSkipsNullDtos() {
        UUID userId = UUID.randomUUID();
        Game g1 = new Game();
        g1.setUniverseId(10L);
        Game g2 = new Game();
        g2.setUniverseId(20L);
        UserRadar r1 = new UserRadar();
        r1.setGame(g1);
        UserRadar r2 = new UserRadar();
        r2.setGame(g2);

        GameResponseDto dto = new GameResponseDto(
                10L, 20L, "Game, \"One\"", "Creator\nInc", 100L, 5000L, 92.5, null, 13500.0);

        when(userRadarRepository.findByUserId(userId)).thenReturn(List.of(r1, r2));
        when(gameService.toGameResponseDto(g1)).thenReturn(dto);
        when(gameService.toGameResponseDto(g2)).thenReturn(null);

        String csv = userRadarService.exportRadarToCsv(userId);

        assertThat(csv).isEqualTo(
                "universeId,rootPlaceId,name,creator,playing,visits,rating,category,estimatedMonthlyRevenueUsd\r\n" +
                "10,20,\"Game, \"\"One\"\"\",\"Creator\nInc\",100,5000,92.5,,13500.0\r\n"
        );
    }

    @Test
    void exportRadarToCsv_returnsHeaderOnlyWhenEmpty() {
        UUID userId = UUID.randomUUID();
        when(userRadarRepository.findByUserId(userId)).thenReturn(List.of());

        String csv = userRadarService.exportRadarToCsv(userId);

        assertThat(csv).isEqualTo(
                "universeId,rootPlaceId,name,creator,playing,visits,rating,category,estimatedMonthlyRevenueUsd\r\n"
        );
    }
}
