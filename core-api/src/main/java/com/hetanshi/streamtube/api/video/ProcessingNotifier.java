package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.video.ProcessingService.StatusChanged;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Tells the uploader about progress, but only after the change is really saved. */
@Component
class ProcessingNotifier {

    private final SimpMessagingTemplate messaging;

    ProcessingNotifier(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @TransactionalEventListener
    void onStatusChanged(StatusChanged change) {
        messaging.convertAndSendToUser(change.ownerId().toString(), "/queue/video-status", change.status());
    }
}
