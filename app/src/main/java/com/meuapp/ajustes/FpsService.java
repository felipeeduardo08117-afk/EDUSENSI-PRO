package com.meuapp.ajustes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Set;

public class FpsService extends Service {

    static boolean ligado = false;

    private final Handler tela = new Handler(Looper.getMainLooper());
    private WindowManager janelas;
    private WindowManager.LayoutParams posicao;
    private TextView contador;
    private SharedPreferences prefs;
    private volatile boolean rodando = false;
    private Thread medidor;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        NotificationChannel canal = new NotificationChannel("fps", "Contador de FPS",
                NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(canal);
        startForeground(1, new Notification.Builder(this, "fps")
                .setContentTitle("Contador de FPS ligado")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build());
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        if (contador == null) criarContador();
        contador.setTextSize(prefs.getInt("fps_tamanho", 18));
        if (!rodando) {
            rodando = true;
            ligado = true;
            medidor = new Thread(this::medir);
            medidor.start();
        }
        return START_NOT_STICKY;
    }

    private void criarContador() {
        janelas = getSystemService(WindowManager.class);
        contador = new TextView(this);
        contador.setText("FPS --");
        contador.setTextColor(Color.GREEN);
        contador.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        contador.setBackgroundColor(0x99000000);
        contador.setPadding(16, 6, 16, 6);
        posicao = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        posicao.gravity = Gravity.TOP | Gravity.START;
        posicao.x = prefs.getInt("fps_x", 40);
        posicao.y = prefs.getInt("fps_y", 40);
        final float[] inicio = new float[4];
        contador.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                inicio[0] = e.getRawX();
                inicio[1] = e.getRawY();
                inicio[2] = posicao.x;
                inicio[3] = posicao.y;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                posicao.x = (int) (inicio[2] + e.getRawX() - inicio[0]);
                posicao.y = (int) (inicio[3] + e.getRawY() - inicio[1]);
                janelas.updateViewLayout(contador, posicao);
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                prefs.edit().putInt("fps_x", posicao.x).putInt("fps_y", posicao.y).apply();
            }
            return true;
        });
        janelas.addView(contador, posicao);
    }

    private void medir() {
        MainActivity.executar("dumpsys SurfaceFlinger --timestats -enable");
        while (rodando) {
            MainActivity.executar("dumpsys SurfaceFlinger --timestats -clear");
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
            String saida = MainActivity.executar("dumpsys SurfaceFlinger --timestats -dump"
                    + " | grep -E 'layerName|totalFrames|averageFPS'");
            String texto = ler(saida);
            tela.post(() -> {
                if (contador != null) contador.setText(texto);
            });
        }
        MainActivity.executar("dumpsys SurfaceFlinger --timestats -disable");
    }

    // Pega a camada com mais quadros, dando preferência aos jogos da lista
    private String ler(String saida) {
        Set<String> jogos = prefs.getStringSet("jogos", new HashSet<>());
        String camada = null;
        int quadros = 0;
        long melhor = -1;
        String fps = "--";
        for (String linha : saida.split("\n")) {
            String[] p = linha.split("=", 2);
            if (p.length < 2) continue;
            String chave = p[0].trim(), valor = p[1].trim();
            if (chave.equals("layerName")) {
                camada = valor;
                quadros = 0;
            } else if (camada != null && chave.equals("totalFrames")) {
                try {
                    quadros = Integer.parseInt(valor);
                } catch (NumberFormatException e) {
                    quadros = 0;
                }
            } else if (camada != null && chave.equals("averageFPS")) {
                if (camada.contains(getPackageName())) continue;
                long nota = quadros;
                for (String jogo : jogos) {
                    if (camada.contains(jogo)) nota += 1000000;
                }
                if (nota > melhor) {
                    try {
                        fps = String.valueOf(Math.round(Float.parseFloat(valor)));
                        melhor = nota;
                    } catch (NumberFormatException ignorado) {
                    }
                }
            }
        }
        return "FPS " + fps;
    }

    @Override
    public void onDestroy() {
        rodando = false;
        ligado = false;
        if (medidor != null) medidor.interrupt();
        if (contador != null) janelas.removeView(contador);
        contador = null;
        super.onDestroy();
    }
}
