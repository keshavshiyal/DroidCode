package com.droidcode.database;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class DatabaseManager {

    private static final DatabaseManager INSTANCE = new DatabaseManager();

    private final List<DatabaseProvider> providers = new ArrayList<>();
    private volatile DatabaseProvider activeProvider;

    private DatabaseManager() {}

    public static DatabaseManager getInstance() {
        return INSTANCE;
    }

    public synchronized List<DatabaseProvider> getProviders() {
        return Collections.unmodifiableList(new ArrayList<>(providers));
    }

    public DatabaseProvider getActiveProvider() {
        return activeProvider;
    }

    public boolean hasActiveConnection() {
        DatabaseProvider provider = activeProvider;
        return provider != null && provider.isConnected();
    }

    public synchronized void registerProvider(DatabaseProvider provider) {
        if (provider != null && !providers.contains(provider)) {
            providers.add(provider);
            if (activeProvider == null) {
                activeProvider = provider;
            }
        }
    }

    public synchronized void setActiveProvider(DatabaseProvider provider) {
        this.activeProvider = provider;
        if (provider != null && !providers.contains(provider)) {
            providers.add(provider);
        }
    }

    public synchronized void unregisterProvider(DatabaseProvider provider) {
        providers.remove(provider);
        if (activeProvider == provider) {
            activeProvider = providers.isEmpty() ? null : providers.get(0);
        }
    }

    public String getStatusMessage() {
        DatabaseProvider provider = activeProvider;
        if (provider == null || !provider.isConnected()) {
            return "No active database connection.";
        }
        return "Connected to " + provider.getDisplayName();
    }
}
