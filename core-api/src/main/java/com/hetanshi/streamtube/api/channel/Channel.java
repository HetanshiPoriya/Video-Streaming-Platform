package com.hetanshi.streamtube.api.channel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "channels")
public class Channel {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, updatable = false)
    private UUID ownerId;

    /** Stored in lower case and without the leading "@". */
    @Column(nullable = false, unique = true, length = 50)
    private String handle;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    /** Changed only through atomic SQL updates, never by saving the entity. */
    @Column(nullable = false, updatable = false)
    private long subscriberCount;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Channel() {
    }

    public Channel(UUID ownerId, String handle, String name) {
        this.ownerId = ownerId;
        this.handle = handle;
        this.name = name;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void describe(String description) {
        this.description = description;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public String getHandle() {
        return handle;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public long getSubscriberCount() {
        return subscriberCount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
