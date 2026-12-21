package com.hetanshi.streamtube.api.channel;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelRepository extends JpaRepository<Channel, UUID> {

    Optional<Channel> findByHandle(String handle);

    Optional<Channel> findByOwnerId(UUID ownerId);

    boolean existsByHandle(String handle);
}
