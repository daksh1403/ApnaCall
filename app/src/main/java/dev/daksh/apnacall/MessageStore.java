package dev.daksh.apnacall;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory store of the latest family message. Nothing is written to disk. */
public final class MessageStore {

    public interface Listener {
        void onFamilyMessage(FamilyMessage message);
    }

    private static volatile FamilyMessage latest;
    private static final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private MessageStore() {}

    public static void post(FamilyMessage m) {
        latest = m;
        for (Listener l : new ArrayList<>(listeners)) l.onFamilyMessage(m);
    }

    public static FamilyMessage latest() {
        return latest;
    }

    public static void addListener(Listener l) {
        listeners.add(l);
    }

    public static void removeListener(Listener l) {
        listeners.remove(l);
    }
}
