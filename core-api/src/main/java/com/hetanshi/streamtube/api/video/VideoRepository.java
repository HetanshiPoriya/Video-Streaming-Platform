package com.hetanshi.streamtube.api.video;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface VideoRepository extends JpaRepository<Video, UUID> {

    String OWNED = """
            SELECT v FROM Video v
            WHERE v.id = :id
              AND v.channelId = (SELECT c.id FROM Channel c WHERE c.ownerId = :ownerId)
            """;

    @Query(OWNED)
    Optional<Video> findOwned(UUID id, UUID ownerId);

    /** Makes concurrent changes to one video wait for each other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(OWNED)
    Optional<Video> lockOwned(UUID id, UUID ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Video v WHERE v.id = :id")
    Optional<Video> lockById(UUID id);

    long countByChannelIdAndCreatedAtAfter(UUID channelId, Instant since);

    @Query("SELECT v.id FROM Video v WHERE v.status = :status AND v.updatedAt < :before ORDER BY v.updatedAt")
    List<UUID> findIdsNotTouchedSince(VideoStatus status, Instant before, Limit limit);

    @Modifying
    @Query("UPDATE Video v SET v.updatedAt = :now WHERE v.id = :id")
    void touch(UUID id, Instant now);
}
