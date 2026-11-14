package com.solvehelp.nadoo;

import android.Manifest;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;

import ru.rustore.sdk.pushclient.RuStorePushClient;

@CapacitorPlugin(
    name = "RuStorePush",
    permissions = @Permission(strings = { Manifest.permission.POST_NOTIFICATIONS }, alias = "receive")
)
public class RuStorePushPlugin extends Plugin {

    private static volatile String lastToken;

    static void rememberToken(String token) {
        if (token != null && !token.isBlank()) {
            lastToken = token;
        }
    }

    @PluginMethod
    public void getToken(PluginCall call) {
        String projectId = getContext().getString(R.string.rustore_push_project_id);
        if (projectId == null || projectId.isBlank()) {
            call.resolve();
            return;
        }
        if (lastToken != null) {
            JSObject cached = new JSObject();
            cached.put("token", lastToken);
            call.resolve(cached);
            return;
        }
        try {
            RuStorePushClient.INSTANCE.getToken()
                    .addOnSuccessListener(token -> {
                        try {
                            rememberToken(token);
                            JSObject ret = new JSObject();
                            ret.put("token", token);
                            call.resolve(ret);
                        } catch (Throwable ignored) {
                            call.resolve();
                        }
                    })
                    .addOnFailureListener(err -> {
                        try {
                            call.resolve();
                        } catch (Throwable ignored) {
                            /* ответ уже ушёл */
                        }
                    });
        } catch (Throwable ignored) {
            // Capacitor пробрасывает исключение плагина на главный поток и закрывает приложение.
            call.resolve();
        }
    }
}
