package com.meuapp.ajustes;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

// Mouse Pro: mapeador de teclas para toque na tela (sem root).
// Cada tecla guarda em prefs "config", na chave "map_<codigo>", o texto:
//   modo|x|y|atrasoMs|duracaoMs|delayMs|repetir(0/1)|intervaloMs|aoSoltar
// modo: "tap" (toque ao apertar), "hold" (segura enquanto a tecla estiver apertada),
//       "macro" (toque ao apertar; com repetir=1 repete a cada intervaloMs enquanto segura)
// Teclas sem mapeamento passam normalmente para o jogo.
//
// ENVIO DOS TOQUES:
//  - Principal: Shizuku roda o InjetorToque (um programa como shell) que injeta UM fluxo de toque
//    com todos os dedos juntos. Assim as teclas não se cancelam entre si.
//  - Reserva: se o Shizuku não estiver conectado ou o injetor falhar, usa dispatchGesture
//    (acessibilidade), como antes.
public class MapeadorService extends AccessibilityService {

    static final String PREFIXO = "map_";

    static MapeadorService ativo;
    static float origemX = 0, origemY = 0;

    private static final int DUR = 1;                    // segmento de 1ms (reserva)
    private static final int ID_TOQUE_INICIO = 1000000;
    private static final int FRAME_MS = 8;               // intervalo entre quadros do injetor

    static final int MOUSE_1 = 90001, MOUSE_5 = 90005;
    private static final String[] BOTOES_MOUSE = {"BTN_MOUSE", "BTN_RIGHT", "BTN_MIDDLE", "BTN_SIDE", "BTN_EXTRA"};
    private static final String[] NOMES_MOUSE = {"Mouse L", "Mouse R", "Mouse M", "Mouse 4", "Mouse 5"};

    static int codigoDoBotao(String nome) {
        for (int i = 0; i < BOTOES_MOUSE.length; i++) {
            if (BOTOES_MOUSE[i].equals(nome)) return MOUSE_1 + i;
        }
        return -1;
    }

    static String nomeDoBotao(int codigo) {
        return codigo >= MOUSE_1 && codigo <= MOUSE_5 ? NOMES_MOUSE[codigo - MOUSE_1] : "";
    }

    private MapeadorOverlay overlay;
    private String pacoteAberto;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<Integer, Long> ultimoDisparo = new HashMap<>();
    private final HashMap<Integer, Runnable> agendados = new HashMap<>();
    private final boolean[] joyTeclas = new boolean[4];
    private final LinkedHashMap<Integer, Dedo> dedos = new LinkedHashMap<>();
    private int proximoIdToque = ID_TOQUE_INICIO;
    private boolean tickAgendado = false;
    private final Runnable tick = this::pulsar;

    // ---------- Estado do injetor (Shizuku) ----------
    private volatile Process shell;
    private volatile BufferedWriter escritor;
    private volatile boolean preparando = false;
    private long ultimaTentativa = 0;
    private final ExecutorService fila = Executors.newSingleThreadExecutor();
    private final HashMap<Integer, Integer> slotDe = new HashMap<>();
    private final boolean[] slotUsado = new boolean[10];
    private String ultimoQuadro = "";

    static class Dedo {
        float x, y, px, py;
        long duracao = 1000;
        GestureDescription.StrokeDescription ultimo;
        boolean solto;
        long restanteMs;
        long prazo;                  // hora (uptimeMillis) em que o toque deve soltar
        boolean esperando;
        boolean iniciado;
        float alvoX, alvoY;
        float cfx, cfy;

        Dedo(float x, float y) {
            this.x = x;
            this.y = y;
            this.px = x;
            this.py = y;
            this.cfx = x;
            this.cfy = y;
        }
    }

    static class Config {
        String modo = "tap";
        float x, y;
        long atraso, duracao = 1000, depois;
        boolean repetir;
        long intervalo = 100;
        boolean aoSoltar;

        static Config ler(String s) {
            if (s == null) return null;
            String[] p = s.split("\\|", -1);
            if (p.length < 6) return null;
            try {
                Config c = new Config();
                c.modo = p[0];
                c.x = Float.parseFloat(p[1]);
                c.y = Float.parseFloat(p[2]);
                c.atraso = Math.max(0, Long.parseLong(p[3]));
                c.duracao = Math.max(1, Long.parseLong(p[4]));
                c.depois = Math.max(0, Long.parseLong(p[5]));
                if (p.length >= 8) {
                    c.repetir = p[6].equals("1");
                    c.intervalo = Math.max(20, Long.parseLong(p[7]));
                }
                if (p.length >= 9) c.aoSoltar = p[8].equals("1");
                return c;
            } catch (NumberFormatException erro) {
                return null;
            }
        }

        String texto() {
            return modo + "|" + (int) x + "|" + (int) y + "|" + atraso + "|" + duracao + "|" + depois
                    + "|" + (repetir ? "1" : "0") + "|" + intervalo + "|" + (aoSoltar ? "1" : "0");
        }
    }

    // Diagnóstico: grava eventos em Android/data/com.meuapp.ajustes/files/mapeador_log.txt
    private void registrar(String texto) {
        try {
            java.io.File pasta = getExternalFilesDir(null);
            if (pasta == null) return;
            java.io.FileWriter w = new java.io.FileWriter(new java.io.File(pasta, "mapeador_log.txt"), true);
            w.write(SystemClock.uptimeMillis() + " " + texto + "\n");
            w.close();
        } catch (Exception ignorado) {
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        ativo = this;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (prefs == null) return false;
        if (overlay != null && overlay.aguardandoTecla) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                overlay.tecla(e.getKeyCode());
            }
            return true;
        }
        // F1: mostra/esconde o ícone do menu. F2: abre o jogo em janela, junto com o mapeador.
        if (overlay != null && (e.getKeyCode() == KeyEvent.KEYCODE_F1 || e.getKeyCode() == KeyEvent.KEYCODE_F2)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_F1) overlay.alternarIcone();
                else if (pacoteAberto != null) abrirJanelaFlutuante(pacoteAberto);
            }
            return true;
        }
        if (e.getKeyCode() == prefs.getInt("suspender_tecla", -1)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) alternarSuspensao();
            return true;
        }
        if (overlay != null && e.getKeyCode() == prefs.getInt("tecla_esconder", -1)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                overlay.alternarVisibilidade();
            }
            return true;
        }
        if (joyTratar(e)) return true;

        int tecla = e.getKeyCode();
        registrar("tecla " + tecla + " acao " + e.getAction()
                + " mapeada " + (prefs.getString(PREFIXO + tecla, null) != null));
        Config c = Config.ler(prefs.getString(PREFIXO + tecla, null));
        if (c == null) return false;

        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) teclaBaixo(tecla, c);
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            teclaCima(tecla, c);
            return true;
        }
        return true;
    }

    private void teclaBaixo(final int tecla, final Config c) {
        if (c.aoSoltar && !c.modo.equals("hold")) return;
        long agora = SystemClock.uptimeMillis();
        Long ultimo = ultimoDisparo.get(tecla);
        if (ultimo != null && agora - ultimo < c.depois) return;
        ultimoDisparo.put(tecla, agora);
        cancelar(tecla);

        Runnable inicio;
        if (c.modo.equals("hold")) {
            inicio = () -> segurar(tecla, c);
        } else if (c.modo.equals("macro") && c.repetir) {
            inicio = () -> repetir(tecla, c);
        } else {
            inicio = () -> toque(c.x, c.y, c.duracao);
        }
        agendados.put(tecla, inicio);
        handler.postDelayed(inicio, c.atraso);
    }

    private void teclaCima(int tecla, Config c) {
        cancelar(tecla);
        if (c.modo.equals("hold")) {
            soltar(tecla);
        } else if (c.aoSoltar) {
            toque(c.x, c.y, c.duracao);
        }
    }

    private void cancelar(int tecla) {
        Runnable r = agendados.remove(tecla);
        if (r != null) handler.removeCallbacks(r);
    }

    private void segurar(int tecla, Config c) {
        agendados.remove(tecla);
        float x = c.x, y = c.y;
        if (tecla == MOUSE_1) {
            lHomeX = c.x;
            lHomeY = c.y;
            // o L nasce no HUD mais o deslocamento da vista, mas sempre dentro da tela (senão fica fora e não funciona)
            float[] p = posicaoL(c.x + deslocX, c.y + deslocY);
            x = p[0];
            y = p[1];
        }
        Dedo d = new Dedo(x, y);
        dedos.put(tecla, d);
        agendarTick();
    }

    // posição do botão L dentro da tela (com a mesma margem usada na vista)
    private float[] posicaoL(float x, float y) {
        android.graphics.Point real = new android.graphics.Point();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealSize(real);
        float margem = 40 * getResources().getDisplayMetrics().density;
        return new float[]{
                Math.max(margem, Math.min(real.x - margem, x)),
                Math.max(margem, Math.min(real.y - margem, y))};
    }

    private void soltar(int tecla) {
        Dedo d = dedos.get(tecla);
        if (d != null) {
            d.solto = true;
            agendarTick();
        }
    }

    private void repetir(final int tecla, final Config c) {
        toque(c.x, c.y, c.duracao);
        Runnable proximo = () -> repetir(tecla, c);
        agendados.put(tecla, proximo);
        handler.postDelayed(proximo, c.intervalo);
    }

    private void toque(float x, float y, long duracao) {
        Dedo d = new Dedo(x, y);
        d.restanteMs = Math.max(1, duracao);
        d.prazo = SystemClock.uptimeMillis() + Math.max(5, duracao);
        dedos.put(proximoIdToque++, d);
        agendarTick();
    }

    // ---------- Joystick (W A S D) ----------
    private boolean joyTratar(KeyEvent e) {
        int idx;
        int tecla = e.getKeyCode();
        if (tecla == prefs.getInt("joy_w", KeyEvent.KEYCODE_W)) idx = 0;
        else if (tecla == prefs.getInt("joy_a", KeyEvent.KEYCODE_A)) idx = 1;
        else if (tecla == prefs.getInt("joy_s", KeyEvent.KEYCODE_S)) idx = 2;
        else if (tecla == prefs.getInt("joy_d", KeyEvent.KEYCODE_D)) idx = 3;
        else return false;
        float[] j = lerNums(prefs.getString("joy", null));
        if (j == null) return false;

        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) joyTeclas[idx] = true;
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            joyTeclas[idx] = false;
        } else {
            return true;
        }
        joyAtualizar(j[0], j[1], j[2]);
        return true;
    }

    private void joyAtualizar(float cx, float cy, float raio) {
        boolean algum = joyTeclas[0] || joyTeclas[1] || joyTeclas[2] || joyTeclas[3];
        Dedo d = dedos.get(ID_JOY);
        if (!algum) {
            if (d != null) {
                d.x = cx;
                d.y = cy;
                d.solto = true;
                agendarTick();
            }
            return;
        }
        float dx = (joyTeclas[3] ? 1 : 0) - (joyTeclas[1] ? 1 : 0);
        float dy = (joyTeclas[2] ? 1 : 0) - (joyTeclas[0] ? 1 : 0);
        float tx = cx, ty = cy;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len > 0) {
            tx = cx + dx / len * raio * 1.0f;
            ty = cy + dy / len * raio * 1.0f;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float margem = 48 * dm.density;
        tx = Math.max(margem, Math.min(dm.widthPixels - margem, tx));
        ty = Math.max(margem, Math.min(dm.heightPixels - margem, ty));
        if (d == null) {
            // o toque nasce no centro e já anda para a direção, em duas mensagens seguidas: sem duas etapas na tela
            d = new Dedo(cx, cy);
            dedos.put(ID_JOY, d);
            enviarAgora();
        }
        d.x = tx;
        d.y = ty;
        d.solto = false;
        enviarAgora();
    }

    private static final int ID_JOY = -1;
    private static float[] lerNums(String s) {
        if (s == null) return null;
        String[] p = s.split("\\|");
        if (p.length != 3) return null;
        try {
            return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])};
        } catch (NumberFormatException erro) {
            return null;
        }
    }

    // ---------- Shizuku: iniciar o injetor ----------
    // Abre o InjetorToque como shell (app_process, lendo a classe de dentro do próprio APK).
    // Roda em outra thread para não travar a tela.
    void prepararInjecao() {
        if (escritor != null) return;
        long agora = SystemClock.uptimeMillis();
        if (preparando || agora - ultimaTentativa < 3000) return;
        ultimaTentativa = agora;
        preparando = true;
        final String apk;
        try {
            apk = getPackageManager().getApplicationInfo(getPackageName(), 0).sourceDir;
        } catch (Exception erro) {
            preparando = false;
            return;
        }
        new Thread(() -> {
            try {
                if (!Shizuku.pingBinder()
                        || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    diagnosticar("Shizuku indisponivel ou sem permissao");
                    return;
                }
                Process p = MainActivity.abrirProcesso(
                        "CLASSPATH=" + apk + " app_process /system/bin com.meuapp.ajustes.InjetorToque");
                shell = p;
                escritor = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
                escrever("R\n");
            } catch (Exception erro) {
                derrubarInjecao();
            } finally {
                preparando = false;
            }
        }).start();
    }

    private boolean injetorPronto() {
        if (escritor != null) return true;
        prepararInjecao();
        return false;
    }

    private void derrubarInjecao() {
        registrar("injetor caiu");
        shell = null;
        escritor = null;
        slotDe.clear();
        for (int i = 0; i < slotUsado.length; i++) slotUsado[i] = false;
        ultimoQuadro = "";
    }

    // ---------- Clique do mouse pela seta virtual ----------
    private static final int ID_CLIQUE = -2;
    // id do toque do botão esquerdo: muda a cada troca, para o injetor levantar o antigo e descer o novo
    private int idClique = 4000000;

    // Cada botão do mouse (sem tecla mapeada) tem o seu próprio toque, para vários botões juntos não se cancelarem
    private static final int ID_BOTAO_BASE = -10;

    // Botão esquerdo da seta: o toque nasce no ponto da seta e sai na mesma chamada, sem esperar o relógio.
    void cliqueVirtual(boolean baixo, float x, float y) {
        if (baixo) {
            dedos.put(idClique, new Dedo(x, y));
        } else {
            Dedo d = dedos.get(idClique);
            if (d != null) d.solto = true;
        }
        enviarAgora();
    }

    void cliqueVirtualBotao(int indice, boolean baixo, float x, float y) {
        if (indice == 0) {
            cliqueVirtual(baixo, x, y);
            return;
        }
        int id = ID_BOTAO_BASE - indice;
        if (baixo) {
            dedos.put(id, new Dedo(x, y));
            agendarTick();
        } else {
            Dedo d = dedos.get(id);
            if (d != null) {
                d.solto = true;
                agendarTick();
            }
        }
    }

    // A seta acabou de se mover: se o botão esquerdo está pressionado, o toque vai para a mesma posição agora.
    // A seta está com o botão esquerdo apertado? (a seta só troca o toque nesse caso)
    boolean cliqueAtivo() {
        Dedo d = dedos.get(idClique);
        return d != null && !d.solto;
    }

    // Antecipa a troca do toque: o dedo antigo levanta e um novo desce no ponto dado, no mesmo quadro.
    // Chamado pela seta antes de ela encostar na borda, para não parecer pausa.
    void reancorarClique(float x, float y) {
        Dedo velho = dedos.get(idClique);
        if (velho == null || velho.solto) return;
        velho.solto = true;
        idClique++;
        dedos.put(idClique, new Dedo(x, y));
        enviarAgora();
    }

    void atualizarClique(float x, float y) {
        Dedo d = dedos.get(idClique);
        if (d == null || d.solto) return;
        d.x = x;
        d.y = y;
        enviarAgora();
    }

    // Manda o quadro na hora (sem esperar o relógio de 8 ms). Se o injetor ainda não subiu, agenda normal.
    private void enviarAgora() {
        if (escritor != null) {
            quadroInjecao();
        } else {
            diagnosticar("injetor nao pronto: usando reserva");
            agendarTick();
        }
    }

    // ---------- Shizuku: envio de quadros ----------
    private void escrever(final String s) {
        final BufferedWriter w = escritor;
        if (w == null) return;
        fila.execute(() -> {
            try {
                w.write(s);
                w.flush();
            } catch (IOException erro) {
                derrubarInjecao();
            }
        });
    }

    private int alocarSlot() {
        for (int i = 0; i < slotUsado.length; i++) {
            if (!slotUsado[i]) {
                slotUsado[i] = true;
                return i;
            }
        }
        return -1;
    }

    private final java.util.ArrayList<Integer> soltosNoQuadro = new java.util.ArrayList<>();

    // Um quadro: avança os tempos, tira quem acabou e manda o estado de todos os dedos ativos.
    // O injetor compara com o quadro anterior e levanta quem não está mais na lista.
    private void quadroInjecao() {
        long agora = SystemClock.uptimeMillis();
        for (Dedo d : dedos.values()) {
            if (d.restanteMs > 0 && agora >= d.prazo) {
                d.restanteMs = 0;
                d.solto = true;
            }
        }

        StringBuilder corpo = new StringBuilder();
        int n = 0;
        Iterator<Map.Entry<Integer, Dedo>> it = dedos.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Dedo> e = it.next();
            int chave = e.getKey();
            Dedo d = e.getValue();

            if (d.solto) {
                Integer s = slotDe.remove(chave);
                // o slot só é liberado depois deste quadro, para o toque novo não reaproveitar o mesmo número
                if (s != null) soltosNoQuadro.add(s);
                it.remove();
                continue;
            }

            Integer slotObj = slotDe.get(chave);
            if (slotObj == null) {
                int novo = alocarSlot();
                if (novo < 0) continue;
                slotDe.put(chave, novo);
                slotObj = novo;
            }

            float sx, sy;
            if (d.esperando) {
                sx = d.px;
                sy = d.py;
                d.x = d.alvoX;
                d.y = d.alvoY;
                d.esperando = false;
            } else {
                sx = d.x;
                sy = d.y;
            }
            corpo.append(' ').append(slotObj)
                    .append(' ').append(sx + origemX)
                    .append(' ').append(sy + origemY);
            n++;
        }

        for (int s : soltosNoQuadro) slotUsado[s] = false;
        soltosNoQuadro.clear();

        String quadro = "F " + n + corpo;
        if (!quadro.equals(ultimoQuadro)) {
            ultimoQuadro = quadro;
            escrever(quadro + "\n");
        }
    }

    // Levanta todos os dedos na hora (ao fechar o mapeador ou parar o serviço).
    private void liberarTudoInjecao() {
        if (escritor == null) return;
        ultimoQuadro = "F 0";
        escrever("F 0\n");
        escrever("R\n");
        slotDe.clear();
        for (int i = 0; i < slotUsado.length; i++) slotUsado[i] = false;
    }

    // ---------- Envio de reserva (acessibilidade, quando o Shizuku não está ativo) ----------
    private static final int MAX_VOO = 2;
    private int emVoo = 0;
    private int epoca = 0;
    private int cancelamentos = 0;

    private boolean motorContinuo() {
        return cancelamentos < 3 && prefs.getInt("motor_continuo", 1) == 1;
    }

    private int maxVoo() { return 1; }

    private void agendarTick() {
        handler.removeCallbacks(tick);
        tickAgendado = true;
        handler.post(tick);
    }

    private void adiarTick(long ms) {
        handler.removeCallbacks(tick);
        tickAgendado = true;
        handler.postDelayed(tick, ms);
    }

    private void pulsar() {
        tickAgendado = false;
        if (injetorPronto()) {
            quadroInjecao();
            // só os toques com duração precisam de relógio
            if (temToqueTemporizado()) adiarTick(FRAME_MS);
            return;
        }
        if (dedos.isEmpty()) return;
        if (emVoo >= maxVoo()) {
            adiarTick(5);
            return;
        }
        diagnosticar("reserva (acessibilidade) em uso");
        boolean precisa = enviarPasso();
        if (precisa && motorContinuo() && !dedos.isEmpty()) adiarTick(DUR);
    }

    private boolean enviarPasso() {
        if (dedos.isEmpty()) return false;

        GestureDescription.Builder b = new GestureDescription.Builder();
        List<Integer> fim = new ArrayList<>();
        final HashMap<Integer, float[]> ate = new HashMap<>();
        boolean algum = false;

        for (Map.Entry<Integer, Dedo> e : dedos.entrySet()) {
            Dedo d = e.getValue();
            boolean toque = d.restanteMs > 0;

            if (!toque && !d.iniciado) {
                if (d.solto) {
                    fim.add(e.getKey());
                    continue;
                }
                Path p = new Path();
                p.moveTo(d.px + origemX, d.py + origemY);
                GestureDescription.StrokeDescription aperta = new GestureDescription.StrokeDescription(p, 0, 1, true);
                b.addStroke(aperta);
                d.ultimo = aperta;
                d.iniciado = true;
                if (d.esperando) {
                    d.esperando = false;
                    d.x = d.alvoX;
                    d.y = d.alvoY;
                }
                ate.put(e.getKey(), new float[]{d.px, d.py});
                algum = true;
                continue;
            }

            float x = d.x, y = d.y;
            if (d.esperando) {
                x = d.px;
                y = d.py;
                d.esperando = false;
                if (!d.solto) {
                    d.x = d.alvoX;
                    d.y = d.alvoY;
                }
            }
            if (toque && d.restanteMs > 0) {
                d.restanteMs -= DUR;
                if (d.restanteMs <= 0) d.solto = true;
            }
            boolean parado = x == d.px && y == d.py;
            if (!toque && parado && !d.solto) continue;

            Path p = new Path();
            p.moveTo(d.px + origemX, d.py + origemY);
            if (parado) {
                if (toque) {
                    x += 0.01f;
                    p.lineTo(x + origemX, y + origemY);
                }
            } else {
                p.lineTo(x + origemX, y + origemY);
            }
            long dur = (toque || !parado) ? DUR : 1;
            boolean continua = !d.solto;
            GestureDescription.StrokeDescription parte = d.ultimo == null
                    ? new GestureDescription.StrokeDescription(p, 0, dur, continua)
                    : d.ultimo.continueStroke(p, 0, dur, continua);

            b.addStroke(parte);
            d.ultimo = parte;
            ate.put(e.getKey(), new float[]{x, y});
            d.px = x;
            d.py = y;
            algum = true;
            if (d.solto) fim.add(e.getKey());
        }

        for (Integer k : fim) dedos.remove(k);
        if (!algum) return !dedos.isEmpty() && temPendencia();

        final int ep = epoca;
        emVoo++;
        boolean enviado = dispatchGesture(b.build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gesto) {
                emVoo--;
                if (ep == epoca) confirmar(ate);
                terminou();
            }

            @Override
            public void onCancelled(GestureDescription gesto) {
                emVoo--;
                if (ep == epoca) falhou();
                terminou();
            }
        }, handler);

        if (!enviado) {
            emVoo--;
            if (ep == epoca) falhou();
            return true;
        }
        return temPendencia();
    }

    private boolean temPendencia() {
        for (Dedo d : dedos.values()) {
            if (d.restanteMs > 0 || d.x != d.px || d.y != d.py || d.esperando) return true;
        }
        return false;
    }

    private void confirmar(HashMap<Integer, float[]> ate) {
        for (Map.Entry<Integer, float[]> e : ate.entrySet()) {
            Dedo d = dedos.get(e.getKey());
            if (d != null) {
                d.cfx = e.getValue()[0];
                d.cfy = e.getValue()[1];
            }
        }
    }

    private void falhou() {
        epoca++;
        cancelamentos++;
        recomecar();
    }

    private void recomecar() {
        for (Dedo d : dedos.values()) {
            d.ultimo = null;
            d.iniciado = false;
            d.px = d.cfx;
            d.py = d.cfy;
        }
    }

    private void terminou() {
        if (!motorContinuo() && !dedos.isEmpty()) agendarTick();
    }

    // Teste: abre o jogo em janela flutuante (modo 5 = janela livre), pelo Shizuku.
    // Descobre a tela inicial do jogo e manda o sistema abrir nessa janela.
    void abrirJanelaFlutuante(final String pacote) {
        new Thread(() -> {
            String resultado;
            try {
                if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    resultado = "Shizuku indisponivel";
                } else {
                    String componente = null;
                    Process r = MainActivity.abrirProcesso(
                            "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + pacote);
                    java.io.BufferedReader leitor = new java.io.BufferedReader(
                            new java.io.InputStreamReader(r.getInputStream()));
                    String linha;
                    while ((linha = leitor.readLine()) != null) {
                        if (linha.contains("/")) componente = linha.trim();
                    }
                    r.waitFor();
                    if (componente == null) {
                        resultado = "nao achei a tela inicial do jogo";
                    } else {
                        Process a = MainActivity.abrirProcesso("am start --windowingMode 5 -n " + componente);
                        java.io.BufferedReader saida = new java.io.BufferedReader(
                                new java.io.InputStreamReader(a.getInputStream()));
                        StringBuilder texto = new StringBuilder();
                        while ((linha = saida.readLine()) != null) texto.append(linha).append(' ');
                        a.waitFor();
                        resultado = "janela: " + componente + " | " + texto.toString().trim();
                    }
                }
            } catch (Exception erro) {
                resultado = "erro: " + erro.getMessage();
            }
            final String msg = resultado;
            registrar("janela flutuante -> " + msg);
            handler.post(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        }, "janela-flutuante").start();
    }

    // ---------- Overlay e ciclo de vida ----------
    public void abrirOverlay(String pacote, boolean comIcone) {
        pacoteAberto = pacote;
        handler.post(() -> {
            fecharOverlay();
            prepararInjecao();
            overlay = new MapeadorOverlay(this, pacote);
            overlay.mostrar();
            if (comIcone) overlay.mostrarIcone(true);
        });
    }

    public void fecharOverlay() {
        modoCamera = false;
        vistaAtiva = false;
        liberarTudoInjecao();
        dedos.clear();
        if (overlay != null) {
            overlay.remover();
            overlay = null;
        }
    }

    // Modo de suspensão: liga a vista (o mouse gira a câmera) e esconde a seta
    private boolean modoCamera = false;

    // ---------- Vista (suspensão): o mouse arrasta um dedo fixo na área da vista ----------
    private static final int ID_VISTA_BASE = 3000000;
    // tempo em que os dois dedos ficam juntos na troca da borda (o antigo fica parado e depois levanta)
    private static final long SOBREPOSICAO_MS = 40;
    // deslocamento acumulado da vista (o botão L segurado soma esse deslocamento à posição dele no HUD)
    private float deslocX = 0, deslocY = 0, lHomeX = 0, lHomeY = 0;
    private int idVista = ID_VISTA_BASE;   // cada dedo da vista tem um id novo, para a troca na borda não confundir o injetor
    private boolean vistaAtiva = false;
    private float vistaOx, vistaOy;   // centro da vista (onde o dedo nasce)
    private float vistaX, vistaY;     // posição atual do dedo da vista

    // Cada movimento do mouse anda o dedo na hora, igual à seta (sem esperar o relógio).
    // Sem área e sem troca de dedo: o dedo anda 1:1 com o mouse e só para na borda da tela,
    // como a seta. Assim não há levanta-e-desce (que dava rajada e travamento).
    void mouseMovido(float dx, float dy) {
        if (!modoCamera || !vistaAtiva) {
            diagnosticar("vista ignorada: modoCamera=" + modoCamera + " vistaAtiva=" + vistaAtiva);
            return;
        }
        Dedo d = dedos.get(idVista);
        if (d == null || d.solto) {
            diagnosticar("vista sem dedo: id=" + idVista + " existe=" + (d != null));
            return;
        }

        // 500 = movimento 1:1 com o mouse (ponto de referência). Valores menores ficam mais pesados e lentos.
        // sensibilidade linear, sem aceleração: 1000 = o dedo anda o mesmo que o mouse; 500 = metade
        float kx = prefs.getInt("vista_sensx", 500) / 1000f;
        float ky = prefs.getInt("vista_sensy", 500) / 1000f;

        android.graphics.Point real = new android.graphics.Point();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealSize(real);

        float margem = 40 * getResources().getDisplayMetrics().density;

        // o botão L segurado acompanha o deslocamento da vista (inclusive quando foi apertado depois do movimento)
        deslocX += dx * kx;
        deslocY += dy * ky;
        Dedo l = dedos.get(MOUSE_1);
        if (l != null && !l.solto) {
            l.x = Math.max(margem, Math.min(real.x - margem, lHomeX + deslocX));
            l.y = Math.max(margem, Math.min(real.y - margem, lHomeY + deslocY));
        }
        // perto da borda: troca o dedo antes de encostar. O antigo levanta e um novo desce no ponto da vista,
        // no mesmo quadro, então o giro continua sem pausa. No meio da tela não há troca.
        if (vistaX + dx * kx < margem || vistaY + dy * ky < margem
                || vistaX + dx * kx > real.x - margem || vistaY + dy * ky > real.y - margem) {
            // sobreposição: o novo dedo desce primeiro (no ponto da vista) e o antigo fica parado
            // por um instante antes de levantar. Os dois ficam na tela ao mesmo tempo, sem pausa.
            float ax = vistaOx + dx * kx, ay = vistaOy + dy * ky;
            final Dedo antigo = d;
            antigo.x = vistaX;
            antigo.y = vistaY;
            idVista++;
            dedos.put(idVista, new Dedo(ax, ay));
            vistaX = ax;
            vistaY = ay;
            enviarAgora();
            handler.postDelayed(() -> {
                antigo.solto = true;
                enviarAgora();
            }, SOBREPOSICAO_MS);
            return;
        }
        vistaX += dx * kx;
        vistaY += dy * ky;
        d.x = vistaX;
        d.y = vistaY;
        enviarAgora();
    }

    // Registra no log só de tempos em tempos, para não encher o arquivo
    private long ultimoDiagnostico = 0;

    private void diagnosticar(String texto) {
        long agora = SystemClock.uptimeMillis();
        if (agora - ultimoDiagnostico < 1500) return;
        ultimoDiagnostico = agora;
        registrar(texto);
    }

    private void iniciarVista() {
        String v = prefs.getString("vista", null);
        if (v == null) return;
        String[] p = v.split("\\|");
        if (p.length < 2) return;
        try {
            vistaOx = Float.parseFloat(p[0]);
            vistaOy = Float.parseFloat(p[1]);
        } catch (NumberFormatException erro) {
            return;
        }
        vistaX = vistaOx;
        vistaY = vistaOy;
        vistaAtiva = true;
        idVista++;
        dedos.put(idVista, new Dedo(vistaOx, vistaOy));
        enviarAgora();
    }

    private void soltarVista() {
        vistaAtiva = false;
        lHomeX += deslocX;
        lHomeY += deslocY;
        deslocX = 0;
        deslocY = 0;
        Dedo d = dedos.get(idVista);
        if (d != null) d.solto = true;
        enviarAgora();
    }

    private boolean temToqueTemporizado() {
        for (Dedo d : dedos.values()) {
            if (d.restanteMs > 0) return true;
        }
        return false;
    }

    void alternarSuspensao() {
        modoCamera = !modoCamera;
        if (modoCamera) iniciarVista();
        else soltarVista();
        if (overlay != null) overlay.modoCamera(modoCamera);
    }

    void mouseBotao(String nome, boolean baixo) {
        registrar("mouse " + nome + " baixo " + baixo);
        if (nome.isEmpty()) return;
        if (nome.equals(prefs.getString("suspender_mouse", ""))) {
            if (baixo) alternarSuspensao();
            return;
        }
        int codigo = codigoDoBotao(nome);
        if (codigo < 0) return;
        Config c = Config.ler(prefs.getString(PREFIXO + codigo, null));
        if (c == null) return;
        if (baixo) teclaBaixo(codigo, c);
        else teclaCima(codigo, c);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        ativo = null;
        fecharOverlay();
        onInterrupt();
        return super.onUnbind(intent);
    }

    private final Runnable fecharSeFora = () -> {
        if (overlay != null) fecharOverlay();
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent evento) {
        if (overlay == null || evento.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence janela = evento.getPackageName();
        if (janela == null) return;
        String pkg = janela.toString();
        // o jogo voltou à frente: cancela qualquer fechamento pendente
        if (pkg.equals(pacoteAberto) || pkg.equals(getPackageName())) {
            handler.removeCallbacks(fecharSeFora);
            return;
        }
        if (pkg.contains("systemui") || pkg.contains("inputmethod") || pkg.contains("keyboard")
                || pkg.contains("capture") || pkg.contains("screenshot") || pkg.contains("toolbar")) return;
        // só fecha se a outra janela continuar na frente por um tempo (print, notificação e pop-up passam rápido)
        handler.removeCallbacks(fecharSeFora);
        handler.postDelayed(fecharSeFora, 2500);
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacksAndMessages(null);
        agendados.clear();
        liberarTudoInjecao();
        dedos.clear();
        emVoo = 0;
        epoca++;
        tickAgendado = false;
        for (int i = 0; i < joyTeclas.length; i++) joyTeclas[i] = false;
    }
}
