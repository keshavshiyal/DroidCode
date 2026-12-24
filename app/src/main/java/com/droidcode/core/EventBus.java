package com.droidcode.core;

import android.util.Log;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class EventBus {

    private static final String TAG = "EventBus";

    public interface EventListener<T> {
        void onEvent(T event);
    }

    private static final EventBus INSTANCE = new EventBus();

    private final Map<Class<?>, List<EventListener<?>>> listeners = new ConcurrentHashMap<>();

    private EventBus() {}

    public static EventBus getInstance() {
        return INSTANCE;
    }

    @SuppressWarnings("unchecked")
    public <T> void subscribe(Class<T> eventType, EventListener<T> listener) {
        if (eventType == null || listener == null) return;
        listeners.computeIfAbsent(eventType, k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    public <T> void unsubscribe(Class<T> eventType, EventListener<T> listener) {
        if (eventType == null || listener == null) return;
        List<EventListener<?>> list = listeners.get(eventType);
        if (list != null) {
            list.remove(listener);
        }
    }

    @SuppressWarnings("unchecked")
    public <T> void publish(T event) {
        if (event == null) return;
        List<EventListener<?>> list = listeners.get(event.getClass());
        if (list != null) {
            for (EventListener<?> listener : list) {
                try {
                    ((EventListener<T>) listener).onEvent(event);
                } catch (RuntimeException e) {
                    Log.e(TAG, "EventListener threw while handling " + event.getClass().getSimpleName(), e);
                }
            }
        }
    }
}
