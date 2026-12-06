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
import android.os.SystemClock;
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

    private String comando(String c) {
        return MainActivity.executar(c);
    }

    private static String tirarId(String nome) {
        return nome.replaceAll("#\\d+$", "");
    }

    // Lê só os horários de tela da camada do jogo (leve). Se isso não funcionar neste
    // aparelho, usa as estatísticas do SurfaceFlinger (mais pesado, mas serve em qualquer um).
    private void medir() {
        String camada = null;
        long ultimaBusca = 0;
        int invalidas = 0;
        boolean jaFuncionou = false, bruto = false;
        while (rodando) {
            long agora = SystemClock.elapsedRealtime();
            if (camada == null && agora - ultimaBusca > 2000) {
                camada = acharCamada();
                ultimaBusca = agora;
            }
            String texto = "FPS --";
            if (camada != null) {
                String alvo = bruto ? camada : tirarId(camada);
                int fps = calcular(comando("dumpsys SurfaceFlinger --latency '" + alvo + "'"));
                if (fps < 0) {
                    invalidas++;
                    bruto = !bruto;
                    if (invalidas % 2 == 0) camada = null;
                    if (!jaFuncionou && invalidas >= 10) {
                        medirPelasEstatisticas();
                        return;
                    }
                } else {
                    jaFuncionou = true;
                    invalidas = 0;
                    texto = "FPS " + fps;
                }
            }
            final String t = texto;
            tela.post(() -> {
                if (contador != null) contador.setText(t);
            });
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // Plano B: conta quadros mostrados + descartados entre duas leituras
    private void medirPelasEstatisticas() {
        comando("dumpsys SurfaceFlinger --timestats -clear -enable");
        Map<String, Integer> antes = new HashMap<>();
        long tempoAntes = 0;
        while (rodando) {
            long agora = SystemClock.elapsedRealtimeNanos();
            String saida = comando("dumpsys SurfaceFlinger --timestats -dump"
                    + " | grep -E 'layerName|totalFrames|droppedFrames'");
            Map<String, Integer> quadros = ler(saida);
            if (tempoAntes != 0) {
                String texto = calcularEstatistica(antes, quadros, (agora - tempoAntes) / 1e9);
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
        comando("dumpsys SurfaceFlinger --timestats -disable");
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
            } else if (camada != null
                    && (chave.equals("totalFrames") || chave.equals("droppedFrames"))) {
                try {
                    mapa.merge(camada, Integer.parseInt(valor), Integer::sum);
                } catch (NumberFormatException ignorado) {
                }
            }
        }
        return mapa;
    }

    private String calcularEstatistica(Map<String, Integer> antes, Map<String, Integer> depois,
                                       double segundos) {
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
        return "FPS " + Math.round(novos / segundos);
    }

    // Escolhe a camada do jogo da lista; se não houver, a do app em primeiro plano
    private String acharCamada() {
        String lista = comando("dumpsys SurfaceFlinger --list");
        Set<String> jogos = prefs.getStringSet("jogos", new HashSet<>());
        String achada = escolher(lista, jogos);
        if (achada != null) return achada;
        String foco = comando("dumpsys window | grep -m1 mCurrentFocus");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" ([\\w.]+)/").matcher(foco);
        if (m.find() && !m.group(1).equals(getPackageName())) {
            Set<String> um = new HashSet<>();
            um.add(m.group(1));
            return escolher(lista, um);
        }
        return null;
    }

    private String escolher(String lista, Set<String> pacotes) {
        String primeira = null;
        for (String linha : lista.split("\n")) {
            String nome = linha.trim();
            if (nome.isEmpty() || nome.startsWith("Background for") || nome.startsWith("Bounds for")
                    || nome.contains("ActivityRecord") || nome.contains("Task=")) continue;
            for (String pacote : pacotes) {
                if (!nome.contains(pacote)) continue;
                if (nome.startsWith("SurfaceView")) return nome;
                if (primeira == null) primeira = nome;
            }
        }
        return primeira;
    }

    // Quadros mostrados no último segundo; -1 se a camada sumiu ou ficou parada
    private int calcular(String saidaTexto) {
        long maior = 0;
        java.util.List<Long> tempos = new java.util.ArrayList<>();
        String[] linhas = saidaTexto.split("\n");
        for (int i = 1; i < linhas.length; i++) {
            String[] c = linhas[i].trim().split("\\s+");
            if (c.length < 3) continue;
            try {
                long t = Long.parseLong(c[1]);
                if (t <= 0 || t == Long.MAX_VALUE) continue;
                tempos.add(t);
                if (t > maior) maior = t;
            } catch (NumberFormatException ignorado) {
            }
        }
        if (tempos.isEmpty() || System.nanoTime() - maior > 2_000_000_000L) return -1;
        long menor = maior;
        int n = 0;
        for (long t : tempos) {
            if (t >= maior - 1_000_000_000L) {
                n++;
                if (t < menor) menor = t;
            }
        }
        if (n < 2 || maior == menor) return 0;
        return (int) Math.round((n - 1) / ((maior - menor) / 1e9));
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
