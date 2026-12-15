package com.supportdesk.guide.service;

import com.supportdesk.guide.event.GuidePublishedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * E7-S7: GET /api/guides/updates. Each agent screen holds one server-sent-events stream; after a guide version is
 * published, every open stream gets a "guide-updated" event and the screen asks for its recommendations again.
 * <p>
 * shortcut: the streams live in this instance's memory, so an agent connected to another instance hears nothing; move
 * to a shared broker (or WebSocket with E9) once the app runs on more than one instance.
 */
@Slf4j
@Component
public class GuideUpdateBroadcaster
{
    static final String EVENT = "guide-updated";
    /** The client reconnects when a stream ends; this bounds how long a dead connection is kept. */
    static final Duration STREAM_TIMEOUT = Duration.ofMinutes(30);

    private final List<SseEmitter> streams = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe()
    {
        SseEmitter stream = new SseEmitter(STREAM_TIMEOUT.toMillis());
        streams.add(stream);
        stream.onCompletion(() -> streams.remove(stream));
        stream.onTimeout(stream::complete);
        stream.onError(error -> streams.remove(stream));
        try {
            stream.send(SseEmitter.event().comment("connected"));   // sends the headers now, so the client knows it is open
        } catch (IOException e) {
            streams.remove(stream);
            stream.completeWithError(e);
        }
        return stream;
    }

    /** After commit only: a screen told before the commit would reload and still get the old version. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPublished(GuidePublishedEvent event)
    {
        for (SseEmitter stream : streams) {
            try {
                stream.send(SseEmitter.event().name(EVENT).data(event, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {   // the agent closed the screen
                streams.remove(stream);
            }
        }
        log.info("Guide {} v{} published; told {} open screen(s)", event.guideId(), event.versionNumber(), streams.size());
    }

    int openStreams()
    {
        return streams.size();
    }
}
