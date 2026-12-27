package com.arif.cybertools;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Re-arms the background notification check after the phone restarts
 * or after the app itself is updated, so notifications keep coming
 * outside the app without the user opening it first.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        NotificationCheckReceiver.schedule(context.getApplicationContext());
    }
}
