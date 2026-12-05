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
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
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
        contador.setTextColor(Color.WHITE);
        contador.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        contador.setLetterSpacing(0.3f);
        contador.setBackgroundColor(Color.BLACK);
        contador.setIncludeFontPadding(false);
        contador.setPadding(6, 2, 6, 2);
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

    // Conta os quadros mostrados entre duas leituras e divide pelo tempo real
    private void medir() {
        MainActivity.executar("dumpsys SurfaceFlinger --timestats -clear -enable");
        Map<String, Integer> antes = new HashMap<>();
        long tempoAntes = 0;
        while (rodando) {
            long agora = SystemClock.elapsedRealtimeNanos();
            String saida = MainActivity.executar("dumpsys SurfaceFlinger --timestats -dump"
                    + " | grep -E 'layerName|totalFrames'");
            Map<String, Integer> quadros = ler(saida);
            if (tempoAntes != 0) {
                String texto = calcular(antes, quadros, (agora - tempoAntes) / 1e9);
                tela.post(() -> {
                    if (contador != null) contador.setText(texto);
                });
            }
            antes = quadros;
            tempoAntes = agora;
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
        }
        MainActivity.executar("dumpsys SurfaceFlinger --timestats -disable");
    }

    private Map<String, Integer> ler(String saida) {
        Map<String, Integer> mapa = new HashMap<>();
        String camada = null;
        for (String linha : saida.split("\n")) {
            String[] p = linha.split("=", 2);
            if (p.length < 2) continue;
            String chave = p[0].trim(), valor = p[1].trim();
            if (chave.equals("layerName")) {
                camada = valor;
            } else if (camada != null && chave.equals("totalFrames")) {
                try {
                    mapa.merge(camada, Integer.parseInt(valor), Integer::sum);
                } catch (NumberFormatException ignorado) {
                }
            }
        }
        return mapa;
    }

    // Usa a camada com mais quadros novos, dando preferência aos jogos da lista
    private String calcular(Map<String, Integer> antes, Map<String, Integer> depois, double segundos) {
        Set<String> jogos = prefs.getStringSet("jogos", new HashSet<>());
        long melhor = 0;
        int novos = 0;
        for (Map.Entry<String, Integer> c : depois.entrySet()) {
            if (c.getKey().contains(getPackageName()) || !antes.containsKey(c.getKey())) continue;
            int diferenca = c.getValue() - antes.get(c.getKey());
            if (diferenca <= 0) continue;
            long nota = diferenca;
            for (String jogo : jogos) {
                if (c.getKey().contains(jogo)) nota += 1000000;
            }
            if (nota > melhor) {
                melhor = nota;
                novos = diferenca;
            }
        }
        if (novos == 0) return "FPS --";
        return "FPS " + Math.min(Math.round(novos / segundos), maximoDaTela());
    }

    private long maximoDaTela() {
        float maximo = 60;
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        for (Display.Mode m : d.getSupportedModes()) {
            maximo = Math.max(maximo, m.getRefreshRate());
        }
        return Math.round(maximo);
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
