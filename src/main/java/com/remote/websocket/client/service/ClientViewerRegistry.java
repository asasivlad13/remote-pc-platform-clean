package com.remote.websocket.client.service;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Component
public class ClientViewerRegistry {

    private final Map<Long, Set<WebSocketSession>> viewers = new HashMap<>();

    /**
     * Compatibility method for existing callers.
     */
    public synchronized void addViewer(Long pcId, WebSocketSession session) {
        addViewerWithTransition(pcId, session);
    }

    /**
     * Compatibility method for existing callers.
     */
    public synchronized void removeViewer(Long pcId, WebSocketSession session) {
        removeViewerWithTransition(pcId, session);
    }

    /**
     * Adds a viewer and returns the before/after counts as one atomic operation.
     * A repeated registration of the same session does not change the count.
     */
    public synchronized ViewerTransition addViewerWithTransition(
            Long pcId,
            WebSocketSession session
    ) {
        requireArguments(pcId, session);

        Set<WebSocketSession> sessions =
                viewers.computeIfAbsent(pcId, ignored -> new HashSet<>());

        int before = sessions.size();
        boolean changed = sessions.add(session);
        return new ViewerTransition(pcId, before, sessions.size(), changed);
    }

    /**
     * Removes a viewer from one PC. Removing an absent viewer is a no-op.
     */
    public synchronized ViewerTransition removeViewerWithTransition(
            Long pcId,
            WebSocketSession session
    ) {
        requireArguments(pcId, session);

        Set<WebSocketSession> sessions = viewers.get(pcId);
        if (sessions == null) {
            return new ViewerTransition(pcId, 0, 0, false);
        }

        int before = sessions.size();
        boolean changed = sessions.remove(session);
        int after = sessions.size();

        if (sessions.isEmpty()) {
            viewers.remove(pcId);
        }

        return new ViewerTransition(pcId, before, after, changed);
    }

    /**
     * A defensive snapshot: callers cannot mutate the registry's internal set.
     */
    public synchronized Set<WebSocketSession> getViewers(Long pcId) {
        if (pcId == null) {
            return Set.of();
        }
        Set<WebSocketSession> sessions = viewers.get(pcId);
        return sessions == null ? Set.of() : Set.copyOf(sessions);
    }

    public synchronized int getViewerCount(Long pcId) {
        if (pcId == null) {
            return 0;
        }
        Set<WebSocketSession> sessions = viewers.get(pcId);
        return sessions == null ? 0 : sessions.size();
    }

    /**
     * Compatibility method for existing callers.
     */
    public synchronized void removeSessionEverywhere(WebSocketSession session) {
        removeSessionEverywhereWithTransitions(session);
    }

    /**
     * Removes one WebSocket connection from every PC and returns only changes.
     * The returned set includes transitions to zero viewers.
     */
    public synchronized Set<ViewerTransition> removeSessionEverywhereWithTransitions(
            WebSocketSession session
    ) {
        if (session == null) {
            throw new IllegalArgumentException("WebSocket session must not be null");
        }

        Set<ViewerTransition> changes = new HashSet<>();
        var iterator = viewers.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Long, Set<WebSocketSession>> entry = iterator.next();
            Set<WebSocketSession> sessions = entry.getValue();
            int before = sessions.size();

            if (sessions.remove(session)) {
                int after = sessions.size();
                changes.add(new ViewerTransition(entry.getKey(), before, after, true));
                if (sessions.isEmpty()) {
                    iterator.remove();
                }
            }
        }

        return Set.copyOf(changes);
    }

    private void requireArguments(Long pcId, WebSocketSession session) {
        if (pcId == null || pcId <= 0) {
            throw new IllegalArgumentException("pcId must be positive");
        }
        if (session == null) {
            throw new IllegalArgumentException("WebSocket session must not be null");
        }
    }

    public record ViewerTransition(
            Long pcId,
            int before,
            int after,
            boolean changed
    ) {
        public boolean firstViewerJoined() {
            return changed && before == 0 && after == 1;
        }

        public boolean lastViewerLeft() {
            return changed && before == 1 && after == 0;
        }
    }
}
