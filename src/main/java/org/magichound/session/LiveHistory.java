package org.magichound.session;

import org.magichound.gate.DecodedMessage;

import java.util.*;

/** Demote older interpretations to frame-only history before evicting their browsing rows. */
final class LiveHistory {
    private record Detail(DecodedMessage message, long cost) {}

    private final LinkedHashMap<Long, Detail> detailed = new LinkedHashMap<>();
    private final LinkedHashMap<Long, SessionStore.SavedFrame> frames = new LinkedHashMap<>();
    private final LinkedHashSet<Long> frameOnly = new LinkedHashSet<>();
    private final Map<Long, Integer> pins = new HashMap<>();
    private final Set<Long> pendingDetail = new HashSet<>(), pendingRemoval = new HashSet<>();
    private final long budget;
    private long detailBytes, plainBytes;

    LiveHistory(long tierBudget) {
        budget = tierBudget;
    }

    List<Long> add(long id, SessionStore.SavedFrame frame, DecodedMessage detail) {
        if (detail == null) {
            frames.put(id, frame);
            addPlain(id);
            return trim();
        }
        long cost = cost(frame) + 2L * (detail.payload() == null ? 0 : detail.payload().length());
        for (var s : detail.arguments().values()) cost += 2L * s.length();
        cost += 2L * detail.payloadValue().toString().length();
        for (var v : detail.argumentValues().values()) cost += 2L * v.toString().length();
        for (var child : detail.children()) cost += 2L * child.toString().length();
        frames.put(id, frame);
        detailed.put(id, new Detail(detail, cost));
        detailBytes += cost;
        return trim();
    }

    GateFrame get(long id) {
        var frame = frames.get(id);
        if (frame == null) return null;
        Detail detail = detailed.get(id);
        return new GateFrame(frame, detail == null ? null : detail.message);
    }

    record GateFrame(SessionStore.SavedFrame frame, DecodedMessage detail) {}

    void pin(long id) {
        if (frames.containsKey(id)) pins.merge(id, 1, Integer::sum);
    }

    List<Long> release(long id) {
        if (!pins.containsKey(id)) return List.of();
        if (pins.merge(id, -1, Integer::sum) > 0) return List.of();
        pins.remove(id);
        if (pendingDetail.remove(id)) demote(id);
        var removed = new ArrayList<Long>();
        if (pendingRemoval.remove(id)) remove(id, removed);
        removed.addAll(trim());
        return removed;
    }

    private List<Long> trim() {
        var removed = new ArrayList<Long>();
        if (detailBytes > budget) {
            // Snapshot only the oldest entries needed, allowing pinned entries to stay visible.
            var it = detailed.entrySet().iterator();
            while (detailBytes > budget && it.hasNext()) {
                var entry = it.next();
                long id = entry.getKey();
                if (pins.containsKey(id)) {
                    pendingDetail.add(id);
                    continue;
                }
                detailBytes -= entry.getValue().cost;
                it.remove();
                addPlain(id);
            }
        }
        if (plainBytes > budget) {
            var it = frameOnly.iterator();
            while (plainBytes > budget && it.hasNext()) {
                long id = it.next();
                if (pins.containsKey(id)) {
                    pendingRemoval.add(id);
                    continue;
                }
                it.remove();
                plainBytes -= cost(frames.remove(id));
                removed.add(id);
            }
        }
        return removed;
    }

    private void demote(long id) {
        var detail = detailed.remove(id);
        if (detail != null) {
            detailBytes -= detail.cost;
            addPlain(id);
        }
    }

    private void addPlain(long id) {
        frameOnly.add(id);
        plainBytes += cost(frames.get(id));
    }

    private void remove(long id, List<Long> removed) {
        if (frameOnly.remove(id)) {
            plainBytes -= cost(frames.remove(id));
            removed.add(id);
        }
    }

    private static long cost(SessionStore.SavedFrame frame) {
        return frame.bytes().length + 256L;
    }
}
