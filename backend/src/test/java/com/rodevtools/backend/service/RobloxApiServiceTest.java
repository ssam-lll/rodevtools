package com.rodevtools.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rodevtools.backend.dto.RobloxGameDataDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RobloxApiServiceTest {

    @Mock
    private RestClient restClient;

    @Mock
    @SuppressWarnings("rawtypes")
    private RestClient.RequestHeadersUriSpec requestHeadersUriSpec;

    @Mock
    @SuppressWarnings("rawtypes")
    private RestClient.RequestHeadersSpec requestHeadersSpec;

    @Mock
    private RestClient.ResponseSpec responseSpec;

    private RobloxApiService robloxApiService;

    @BeforeEach
    void setUp() {
        robloxApiService = new RobloxApiService(restClient, new ObjectMapper());
        lenient().when(restClient.get()).thenReturn(requestHeadersUriSpec);
        lenient().when(requestHeadersUriSpec.uri(anyString())).thenReturn(requestHeadersSpec);
        lenient().when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
    }

    @Test
    void fetchGamesBatch_returnsEmptyForNullOrEmptyInput() {
        assertThat(robloxApiService.fetchGamesBatch(null)).isEmpty();
        assertThat(robloxApiService.fetchGamesBatch(List.of())).isEmpty();
        verifyNoInteractions(restClient);
    }

    @Test
    void fetchGamesBatch_parsesGamesAndVotes() {
        String gamesJson = """
                {
                  "data": [
                    {
                      "id": 123,
                      "rootPlaceId": 456,
                      "name": "Cool Game",
                      "description": "Fun description",
                      "visits": 10000,
                      "playing": 250,
                      "creator": { "id": 77, "name": "StudioX" },
                      "created": "2024-01-15T10:30:00Z",
                      "updated": "2025-02-20T12:00:00Z"
                    }
                  ]
                }
                """;
        String votesJson = """
                {
                  "data": [
                    { "id": 123, "upVotes": 900, "downVotes": 100 }
                  ]
                }
                """;

        when(responseSpec.body(String.class)).thenReturn(gamesJson, votesJson);

        List<RobloxGameDataDto> result = robloxApiService.fetchGamesBatch(List.of(123L));

        assertThat(result).hasSize(1);
        RobloxGameDataDto dto = result.get(0);
        assertThat(dto.universeId()).isEqualTo(123L);
        assertThat(dto.rootPlaceId()).isEqualTo(456L);
        assertThat(dto.gameName()).isEqualTo("Cool Game");
        assertThat(dto.description()).isEqualTo("Fun description");
        assertThat(dto.visits()).isEqualTo(10000L);
        assertThat(dto.playing()).isEqualTo(250L);
        assertThat(dto.likes()).isEqualTo(900L);
        assertThat(dto.dislikes()).isEqualTo(100L);
        assertThat(dto.creatorName()).isEqualTo("StudioX");
        assertThat(dto.creatorId()).isEqualTo(77L);
        assertThat(dto.robloxCreatedAt()).isEqualTo(LocalDateTime.of(2024, 1, 15, 10, 30, 0));
        assertThat(dto.robloxUpdatedAt()).isEqualTo(LocalDateTime.of(2025, 2, 20, 12, 0, 0));
    }

    @Test
    void fetchGamesBatch_handlesNullRootPlaceAndInvalidDatesAndVotesFailure() {
        String gamesJson = """
                {
                  "data": [
                    {
                      "id": 123,
                      "rootPlaceId": null,
                      "name": "No Place",
                      "description": "",
                      "visits": 10,
                      "playing": 5,
                      "creator": { "id": 1, "name": "Dev" },
                      "created": "not-a-date",
                      "updated": ""
                    }
                  ]
                }
                """;

        when(responseSpec.body(String.class))
                .thenReturn(gamesJson)
                .thenThrow(new RuntimeException("votes API down"));

        List<RobloxGameDataDto> result = robloxApiService.fetchGamesBatch(List.of(123L));

        assertThat(result).hasSize(1);
        RobloxGameDataDto dto = result.get(0);
        assertThat(dto.rootPlaceId()).isNull();
        assertThat(dto.likes()).isZero();
        assertThat(dto.dislikes()).isZero();
        assertThat(dto.robloxCreatedAt()).isNotNull();
        assertThat(dto.robloxUpdatedAt()).isNotNull();
    }

    @Test
    void fetchGamesBatch_skipsVotesWhenGamesDataEmpty() {
        when(responseSpec.body(String.class)).thenReturn("{\"data\":[]}");

        List<RobloxGameDataDto> result = robloxApiService.fetchGamesBatch(List.of(123L));

        assertThat(result).isEmpty();
        verify(requestHeadersUriSpec, times(1)).uri(contains("/v1/games?universeIds="));
        verify(requestHeadersUriSpec, never()).uri(contains("/v1/games/votes"));
    }

    @Test
    void fetchGamesBatch_chunksRequestsOfFiftyAndContinuesOnError() {
        List<Long> ids = LongStream.rangeClosed(1, 51).boxed().toList();
        String secondChunkGames = """
                {
                  "data": [
                    { "id": 51, "rootPlaceId": 510, "name": "Game 51", "description": "", "visits": 1, "playing": 1, "creator": { "id": 1, "name": "Dev" }, "created": "2024-01-01T00:00:00Z", "updated": "2024-01-01T00:00:00Z" }
                  ]
                }
                """;
        String secondChunkVotes = "{\"data\":[{\"id\":51,\"upVotes\":5,\"downVotes\":1}]}";

        when(responseSpec.body(String.class))
                .thenThrow(new RuntimeException("first chunk failed"))
                .thenReturn(secondChunkGames, secondChunkVotes);

        List<RobloxGameDataDto> result = robloxApiService.fetchGamesBatch(ids);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).universeId()).isEqualTo(51L);
        verify(requestHeadersUriSpec, times(2)).uri(contains("/v1/games?universeIds="));
    }

    @Test
    void resolvePlaceIdToUniverseId_returnsEmptyForInvalidIds() {
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(null)).isEmpty();
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(0L)).isEmpty();
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(-5L)).isEmpty();
        verifyNoInteractions(restClient);
    }

    @Test
    void resolvePlaceIdToUniverseId_returnsUniverseIdWhenPositive() {
        when(responseSpec.body(String.class)).thenReturn("{\"universeId\": 98765}");

        Optional<Long> result = robloxApiService.resolvePlaceIdToUniverseId(12345L);

        assertThat(result).contains(98765L);
    }

    @Test
    void resolvePlaceIdToUniverseId_returnsEmptyOnBlankNullZeroOrException() {
        when(responseSpec.body(String.class))
                .thenReturn("")
                .thenReturn("{\"universeId\": null}")
                .thenReturn("{\"universeId\": 0}")
                .thenThrow(new RuntimeException("HTTP error"));

        assertThat(robloxApiService.resolvePlaceIdToUniverseId(1L)).isEmpty();
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(2L)).isEmpty();
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(3L)).isEmpty();
        assertThat(robloxApiService.resolvePlaceIdToUniverseId(4L)).isEmpty();
    }

    @Test
    void fetchGameByUniverseId_handlesInvalidAndValidIds() {
        assertThat(robloxApiService.fetchGameByUniverseId(null)).isEmpty();
        assertThat(robloxApiService.fetchGameByUniverseId(0L)).isEmpty();
        assertThat(robloxApiService.fetchGameByUniverseId(-1L)).isEmpty();

        String gamesJson = "{\"data\":[{\"id\":10,\"rootPlaceId\":20,\"name\":\"Ten\",\"description\":\"d\",\"visits\":1,\"playing\":2,\"creator\":{\"id\":3,\"name\":\"c\"}}]}";
        String votesJson = "{\"data\":[]}";
        when(responseSpec.body(String.class)).thenReturn(gamesJson, votesJson);

        Optional<RobloxGameDataDto> result = robloxApiService.fetchGameByUniverseId(10L);

        assertThat(result).isPresent();
        assertThat(result.get().universeId()).isEqualTo(10L);
    }

    @Test
    void fetchGameData_usesResolvedUniverseIdWhenAvailableAndFallsBackOtherwise() {
        String gamesJson = "{\"data\":[{\"id\":999,\"rootPlaceId\":111,\"name\":\"Resolved\",\"description\":\"d\",\"visits\":1,\"playing\":2,\"creator\":{\"id\":3,\"name\":\"c\"}}]}";
        String votesJson = "{\"data\":[]}";
        when(responseSpec.body(String.class))
                .thenReturn("{\"universeId\": 999}", gamesJson, votesJson);

        Optional<RobloxGameDataDto> resolved = robloxApiService.fetchGameData(111L);
        assertThat(resolved).isPresent();
        assertThat(resolved.get().universeId()).isEqualTo(999L);

        when(responseSpec.body(String.class))
                .thenReturn("{\"universeId\": null}", gamesJson, votesJson);

        Optional<RobloxGameDataDto> fallback = robloxApiService.fetchGameData(999L);
        assertThat(fallback).isPresent();
        assertThat(fallback.get().universeId()).isEqualTo(999L);

        assertThat(robloxApiService.fetchGameData(null)).isEmpty();
        assertThat(robloxApiService.fetchGameData(0L)).isEmpty();
    }
}
