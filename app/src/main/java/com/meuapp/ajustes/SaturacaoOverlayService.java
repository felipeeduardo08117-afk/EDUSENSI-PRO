package com.meuapp.ajustes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.BlendMode;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.view.View;
import android.view.WindowManager;

// É o método real do "Sense Ultra Pro": uma janela transparente (overlay) por cima de tudo,
// pintada com um modo de mistura SATURATION do Android. Isso faz o sistema combinar a cor dessa
// janela com o que está embaixo (incluindo o jogo) sem o app precisar ler um pixel sequer —
// é o próprio compositor do Android (SurfaceFlinger) quem faz a conta. Por isso funciona com
// qualquer celular e sem root: só precisa da permissão "Aparecer sobre outros apps".
public class SaturacaoOverlayService extends Service {

    static boolean ligado = false;

    private WindowManager janelas;
    private View camada;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        NotificationChannel canal = new NotificationChannel("saturacao", "Saturação turbo",
                NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(canal);
        startForeground(2, new Notification.Builder(this, "saturacao")
                .setContentTitle("Saturação turbo ligada")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build());
        int alpha = i != null ? i.getIntExtra("alpha", 0) : 0;
        if (camada == null) criarCamada();
        camada.setAlpha(Math.max(0f, Math.min(1f, alpha / 255f)));
        ligado = true;
        return START_NOT_STICKY;
    }

    private void criarCamada() {
        janelas = getSystemService(WindowManager.class);
        camada = new View(this) {
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                if (Build.VERSION.SDK_INT >= 29) {
                    android.graphics.Paint p = new android.graphics.Paint();
                    p.setColor(Color.RED); // a cor em si não importa: o modo SATURATION usa só a
                    // saturação dela (100%) e pega o matiz/brilho de quem está embaixo
                    p.setBlendMode(BlendMode.SATURATION);
                    c.drawRect(0, 0, getWidth(), getHeight(), p);
                }
            }
        };
        camada.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WindowManager.LayoutParams posicao = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        janelas.addView(camada, posicao);
    }

    @Override
    public void onDestroy() {
        if (camada != null && janelas != null) {
            try {
                janelas.removeView(camada);
            } catch (Exception ignorado) {
            }
        }
        ligado = false;
        super.onDestroy();
    }
}
