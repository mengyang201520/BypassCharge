package com.bypasscharge.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机后把守护服务拉起来，否则重启之后"自动旁路"就没人管了。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            GameWatchService.start(context);
        } catch (Throwable ignored) {
        }
    }
}
