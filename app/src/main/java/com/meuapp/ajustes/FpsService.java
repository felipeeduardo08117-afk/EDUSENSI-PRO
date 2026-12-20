package com.meuapp.ajustes;

import android.provider.Settings;
import android.widget.Toast;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
    private Thread medidorTemp;
    private volatile String fpsTexto = "FPS --";
    private volatile String tempTexto = "T --";
    private boolean mostrarFps = true, mostrarTemp = false;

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
        // Sem a permissão "Sobrepor a outros apps", o contador não pode ser desenhado: desliga sem travar o app
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Ative 'Sobrepor a outros apps' para o contador de FPS.", Toast.LENGTH_LONG).show();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        // Mostra o FPS, a temperatura ou os dois (conforme o menu Desempenho). Se nenhum estiver ligado, desliga.
        mostrarFps = fpsOn(prefs);
        mostrarTemp = tempOn(prefs);
        if (!mostrarFps && !mostrarTemp) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (contador == null) {
            try {
                criarContador();
            } catch (RuntimeException erro) {
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        contador.setTextSize(prefs.getInt("fps_tamanho", 16));
        if (!rodando) {
            rodando = true;
            ligado = true;
            atualizarTexto();
            if (mostrarFps) {
                medidor = new Thread(this::medir);
                medidor.start();
            }
            if (mostrarTemp) {
                medidorTemp = new Thread(this::medirTemperatura);
                medidorTemp.start();
            }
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

    static boolean fpsOn(SharedPreferences p) {
        return p.getBoolean("fps_on", true);
    }

    static boolean tempOn(SharedPreferences p) {
        return p.getBoolean("temp_on", false);
    }

    static boolean algumAtivo(SharedPreferences p) {
        return fpsOn(p) || tempOn(p);
    }

    // Liga, desliga ou troca o que aparece no contador (reinicia o serviço para aplicar)
    static void aplicar(final android.content.Context c) {
        c.stopService(new Intent(c, FpsService.class));
        SharedPreferences p = c.getSharedPreferences("config", android.content.Context.MODE_PRIVATE);
        if (algumAtivo(p)) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    () -> c.startForegroundService(new Intent(c, FpsService.class)), 300);
        }
    }

    private String comando(String c) {
        return MainActivity.executar(c);
    }

    private static String tirarId(String nome) {
        return nome.replaceAll("#\\d+$", "");
    }

    private volatile Process fluxo;

    // Procura todas as camadas do jogo, testa cada uma e acompanha as melhores juntas.
    // O número mostrado é o da camada que mais entrega quadros (a do jogo de verdade).
    private void medir() {
        int falhas = 0;
        boolean jaFuncionou = false;
        while (rodando) {
            List<String> alvos = testarCamadas(acharCamadas());
            if (alvos.isEmpty()) {
                falhas++;
                postar("FPS --");
                if (!jaFuncionou && falhas >= 4) {
                    medirPelasEstatisticas();
                    return;
                }
                if (!dormir(800)) return;
                continue;
            }
            jaFuncionou = true;
            falhas = 0;
            lerFluxo(alvos);
        }
    }

    // Devolve (até 3) nomes que funcionam, das camadas com mais quadros
    private List<String> testarCamadas(List<String> camadas) {
        final List<String> nomes = new ArrayList<>();
        final List<Integer> valores = new ArrayList<>();
        for (String camada : camadas) {
            if (!rodando) break;
            for (String nome : new String[]{tirarId(camada), camada}) {
                int v = calcular(comando("dumpsys SurfaceFlinger --latency '" + nome + "'"));
                if (v >= 0) {
                    int pos = 0;
                    while (pos < valores.size() && valores.get(pos) >= v) pos++;
                    nomes.add(pos, nome);
                    valores.add(pos, v);
                    break;
                }
            }
        }
        return nomes.size() > 3 ? new ArrayList<>(nomes.subList(0, 3)) : nomes;
    }

    private boolean dormir(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    private String ultimo = "";

    private void postar(String t) {
        fpsTexto = t;
        atualizarTexto();
    }

    // Junta o FPS e a temperatura no mesmo contador, com o mesmo estilo
    private synchronized void atualizarTexto() {
        StringBuilder s = new StringBuilder();
        if (mostrarFps) s.append(fpsTexto);
        if (mostrarFps && mostrarTemp) s.append("   ");
        if (mostrarTemp) s.append(tempTexto);
        String t = s.toString();
        if (t.equals(ultimo)) return;
        ultimo = t;
        tela.post(() -> {
            if (contador != null) contador.setText(t);
        });
    }

    // Temperatura do processador, 1 vez a cada 2 segundos
    private void medirTemperatura() {
        while (rodando) {
            int c = lerTemperaturaCpu();
            tempTexto = c < 0 ? "T --" : "T " + c + "°";
            atualizarTexto();
            if (!dormir(2000)) return;
        }
    }

    private boolean zonasSalvas = false;

    // Lê todas as zonas térmicas pelo Shizuku e pega a mais quente entre CPU e GPU
    private int lerTemperaturaCpu() {
        String saida = comando("for z in /sys/class/thermal/thermal_zone*; do echo $z $(cat $z/type | tr ' ' _) $(cat $z/temp); done");
        if (!zonasSalvas) {
            zonasSalvas = true;
            salvarZonas(saida);
        }
        int maior = -1;
        for (String linha : saida.split("\n")) {
            String[] p = linha.trim().split(" ");
            if (p.length < 3 || !eCpuOuGpu(p[1])) continue;
            try {
                int v = Integer.parseInt(p[2].trim());
                if (v > 1000) v = v / 1000;   // algumas zonas dão em milésimos de grau
                if (v < 0 || v > 110) continue; // leitura absurda: ignora
                maior = Math.max(maior, v);
            } catch (NumberFormatException erro) {
                // zona sem leitura: ignora
            }
        }
        return maior;
    }

    private static boolean eCpuOuGpu(String tipo) {
        String t = tipo.toLowerCase();
        return t.contains("cpu") || t.contains("gpu") || t.contains("mali") || t.contains("tsens")
                || t.contains("soc") || t.contains("big") || t.contains("little");
    }

    // Guarda a lista completa das zonas em um arquivo, para conferir qual sensor é cada um
    private void salvarZonas(String saida) {
        try {
            java.io.File pasta = getExternalFilesDir(null);
            if (pasta == null) return;
            java.io.FileWriter w = new java.io.FileWriter(new java.io.File(pasta, "temperaturas.txt"));
            w.write("zona tipo temperatura_bruta\n");
            w.write(saida);
            w.close();
        } catch (java.io.IOException erro) {
            // sem permissão de escrita: segue sem o arquivo
        }
    }

    // Um processo só lê todas as camadas escolhidas, 1 vez por segundo
    private void lerFluxo(List<String> alvos) {
        StringBuilder script = new StringBuilder("n=0; while [ $n -lt 5000 ]; do ");
        for (String alvo : alvos) {
            script.append("nice -n 19 dumpsys SurfaceFlinger --latency '")
                    .append(alvo.replace("'", "")).append("' 2>/dev/null; echo ==CAMADA==; ");
        }
        script.append("echo ==FIM==; n=$((n+1)); sleep 1; done");
        Process p = null;
        int paradas = 0;
        try {
            p = MainActivity.abrirProcesso(script.toString());
            fluxo = p;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder bloco = new StringBuilder();
            int melhor = -1;
            String linha;
            while (rodando && (linha = r.readLine()) != null) {
                if (linha.equals("==CAMADA==")) {
                    melhor = Math.max(melhor, calcular(bloco.toString()));
                    bloco.setLength(0);
                } else if (linha.equals("==FIM==")) {
                    if (melhor < 0) {
                        postar("FPS --");
                        if (++paradas >= 3) break;
                    } else {
                        paradas = 0;
                        postar("FPS " + melhor);
                    }
                    melhor = -1;
                } else {
                    bloco.append(linha).append('\n');
                }
            }
        } catch (Exception ignorado) {
        } finally {
            fluxo = null;
            if (p != null) p.destroy();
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
                postar(texto);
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

    // Todas as camadas do(s) jogo(s) da lista; se não houver, as do app em primeiro plano
    private List<String> acharCamadas() {
        String lista = comando("dumpsys SurfaceFlinger --list");
        Set<String> jogos = prefs.getStringSet("jogos", new HashSet<>());
        List<String> achadas = escolher(lista, jogos);
        if (!achadas.isEmpty()) return achadas;
        String foco = comando("dumpsys window | grep -m1 mCurrentFocus");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" ([\\w.]+)/").matcher(foco);
        if (m.find() && !m.group(1).equals(getPackageName())) {
            Set<String> um = new HashSet<>();
            um.add(m.group(1));
            return escolher(lista, um);
        }
        return achadas;
    }

    private List<String> escolher(String lista, Set<String> pacotes) {
        List<String> r = new ArrayList<>();
        for (String linha : lista.split("\n")) {
            String nome = linha.trim();
            if (nome.isEmpty() || nome.startsWith("Background for") || nome.startsWith("Bounds for")
                    || nome.contains("ActivityRecord") || nome.contains("Task=")
                    || nome.contains(getPackageName())) continue;
            for (String pacote : pacotes) {
                if (nome.contains(pacote) && r.size() < 8 && !r.contains(nome)) r.add(nome);
            }
        }
        return r;
    }

    // Quadros mostrados no último segundo; -1 se a camada sumiu ou ficou parada.
    // Usa a maior entre "mostrado na tela" e "quadro pronto": a tela só exibe no ritmo do
    // Hz, mas o jogo pode preparar quadros mais rápido que isso (é o que apps como o
    // GPU Watch contam como "swap").
    private int calcular(String saidaTexto) {
        int tela = contar(saidaTexto, 1);
        int pronto = contar(saidaTexto, 2);
        return Math.max(tela, pronto);
    }

    // coluna 0 = pedido, 1 = mostrado na tela, 2 = quadro pronto
    static int contar(String saidaTexto, int coluna) {
        long maior = 0;
        java.util.List<Long> tempos = new java.util.ArrayList<>();
        String[] linhas = saidaTexto.split("\n");
        for (int i = 1; i < linhas.length; i++) {
            String[] c = linhas[i].trim().split("\\s+");
            if (c.length < 3) continue;
            try {
                long t = Long.parseLong(c[coluna]);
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
        if (medidorTemp != null) medidorTemp.interrupt();
        Process fl = fluxo;
        if (fl != null) fl.destroy();
        if (contador != null) janelas.removeView(contador);
        contador = null;
        super.onDestroy();
    }
}
