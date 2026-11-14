package com.solvehelp.nadoo;

import java.util.List;

import ru.rustore.sdk.pushclient.messaging.exception.RuStorePushClientException;
import ru.rustore.sdk.pushclient.messaging.model.RemoteMessage;
import ru.rustore.sdk.pushclient.messaging.service.RuStoreMessagingService;

public class NadooRuStoreMessagingService extends RuStoreMessagingService {

    @Override
    public void onNewToken(String token) {
        RuStorePushPlugin.rememberToken(token);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
    }

    @Override
    public void onDeletedMessages() {
    }

    @Override
    public void onError(List<? extends RuStorePushClientException> errors) {
    }
}
