package com.solvehelp.nadoo;

import android.app.Application;

import ru.rustore.sdk.pushclient.RuStorePushClient;
import ru.rustore.sdk.pushclient.common.logger.DefaultLogger;

public class NadooApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        String projectId = getString(R.string.rustore_push_project_id);
        if (projectId == null || projectId.isBlank()) {
            return;
        }
        try {
            RuStorePushClient.INSTANCE.init(this, projectId.trim(), new DefaultLogger());
        } catch (Throwable ignored) {
            // Сбой пуша не должен закрывать процесс на старте.
        }
    }
}
