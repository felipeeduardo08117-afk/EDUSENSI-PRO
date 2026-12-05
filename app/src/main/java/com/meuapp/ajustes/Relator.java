package com.meuapp.ajustes;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;
import java.io.OutputStream;

public class Relator extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Thread.UncaughtExceptionHandler padrao = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, "edusensi_erro.txt");
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (OutputStream o = getContentResolver().openOutputStream(u)) {
                    o.write(Log.getStackTraceString(e).getBytes("UTF-8"));
                }
            } catch (Throwable ignorado) {
            }
            padrao.uncaughtException(t, e);
        });
    }
}
