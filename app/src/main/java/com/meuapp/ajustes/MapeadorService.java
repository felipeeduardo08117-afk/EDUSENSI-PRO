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
import android.view.Surface;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

// Mouse Pro: mapeador de teclas para toque na tela (sem root).
// Cada tecla guarda em prefs "config", na chave "map_<codigo>", o texto:
//   modo|x|y|atrasoMs|duracaoMs|delayMs|repetir(0/1)|intervaloMs|aoSoltar
// modo: "tap" (toque ao apertar), "hold" (segura enquanto a tecla estiver apertada),
//       "macro" (toque ao apertar; com repetir=1 repete a cada intervaloMs enquanto segura)
// Teclas sem mapeamento passam normalmente para o jogo.
//
// ENVIO DOS TOQUES:
//  - Principal: Shizuku escreve eventos multitoque direto no dispositivo de toque
//    (sendevent). O Android vê dedos reais, então várias teclas seguradas ao mesmo tempo
//    não se cancelam.
//  - Reserva: se o Shizuku não estiver conectado, usa dispatchGesture (acessibilidade),
//    como antes.
public class MapeadorService extends AccessibilityService {

    static final String PREFIXO = "map_";

    static MapeadorService ativo;
    static float origemX = 0, origemY = 0;

    private static final int DUR = 1;                    // segmento de 1ms (reserva)
    private static final int ID_TOQUE_INICIO = 1000000;
    private static final int FRAME_MS = 8;               // intervalo entre quadros do Shizuku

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

    // ---------- Estado do envio por Shizuku ----------
    private volatile String devTouch = null;             // ex.: /dev/input/event4
    private volatile int maxX = 1080, maxY = 2408;       // faixa do ABS_MT_POSITION_X/Y
    private volatile Process shell;
    private volatile BufferedWriter escritor;
    private volatile boolean preparando = false;
    private long ultimaTentativa = 0;
    private final ExecutorService fila = Executors.newSingleThreadExecutor();
    private final HashMap<Integer, Integer> slotDe = new HashMap<>();
    private final boolean[] slotUsado = new boolean[10];
    private int trackAtual = 1;
    private boolean tocandoAgora = false;

    private static final int EV_SYN = 0, EV_KEY = 1, EV_ABS = 3;
    private static final int BTN_TOUCH = 330;
    private static final int ABS_MT_SLOT = 47, ABS_MT_TOUCH_MAJOR = 48, ABS_MT_POSITION_X = 53,
            ABS_MT_POSITION_Y = 54, ABS_MT_TRACKING_ID = 57;

    static class Dedo {
        float x, y, px, py;
        long duracao = 1000;
        GestureDescription.StrokeDescription ultimo;
        boolean solto;
        long restanteMs;
        boolean esperando;
        boolean iniciado;
        float alvoX, alvoY;
        float cfx, cfy;
        float pendX, pendY;

        Dedo(float x, float y) {
            this.x = x;
            this.y = y;
            this.px = x;
            this.py = y;
            this.cfx = x;
            this.cfy = y;
            this.pendX = x;
            this.pendY = y;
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
        prepararInjecao();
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
        Dedo d = new Dedo(c.x, c.y);
        dedos.put(tecla, d);
        agendarTick();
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
            tx = cx + dx / len * raio * 0.8f;
            ty = cy + dy / len * raio * 0.8f;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float margem = 48 * dm.density;
        tx = Math.max(margem, Math.min(dm.widthPixels - margem, tx));
        ty = Math.max(margem, Math.min(dm.heightPixels - margem, ty));
        if (d == null) {
            d = new Dedo(cx, cy);
            d.esperando = true;
            dedos.put(ID_JOY, d);
        }
        if (d.esperando) {
            d.alvoX = tx;
            d.alvoY = ty;
        } else {
            d.x = tx;
            d.y = ty;
        }
        d.solto = false;
        agendarTick();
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

    // ---------- Shizuku: preparação ----------
    // Descobre o dispositivo de toque (o que tem ABS_MT_POSITION_X/Y) e abre um shell que fica
    // rodando. Roda em outra thread e não trava a tela.
    void prepararInjecao() {
        if (escritor != null && shell != null && shell.isAlive() && devTouch != null) return;
        long agora = SystemClock.uptimeMillis();
        if (preparando || agora - ultimaTentativa < 3000) return;
        ultimaTentativa = agora;
        preparando = true;
        new Thread(() -> {
            try {
                if (!Shizuku.pingBinder()
                        || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    return;
                }
                if (devTouch == null) lerTouch(MainActivity.executar("getevent -pl"));
                if (devTouch == null) return;
                Process p = MainActivity.abrirProcesso("sh");
                shell = p;
                escritor = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
            } catch (Exception erro) {
                derrubarInjecao();
            } finally {
                preparando = false;
            }
        }).start();
    }

    // Procura o dispositivo com ABS_MT_POSITION_X e Y e guarda o caminho e os máximos.
    private void lerTouch(String saida) {
        if (saida == null) return;
        String caminho = null;
        int mx = -1, my = -1;
        Pattern maximo = Pattern.compile("max (\\d+)");
        for (String linha : saida.split("\n")) {
            if (linha.startsWith("add device")) {
                if (devTouch == null && caminho != null && mx > 0 && my > 0) {
                    devTouch = caminho;
                    maxX = mx;
                    maxY = my;
                }
                int i = linha.indexOf("/dev/input/");
                caminho = i >= 0 ? linha.substring(i).trim() : null;
                mx = -1;
                my = -1;
            } else if (linha.contains("ABS_MT_POSITION_X") || linha.contains("ABS_MT_POSITION_Y")) {
                Matcher m = maximo.matcher(linha);
                if (m.find()) {
                    int v = Integer.parseInt(m.group(1));
                    if (linha.contains("ABS_MT_POSITION_X")) mx = v;
                    else my = v;
                }
            }
        }
        if (devTouch == null && caminho != null && mx > 0 && my > 0) {
            devTouch = caminho;
            maxX = mx;
            maxY = my;
        }
    }

    private boolean injetorPronto() {
        if (escritor != null && shell != null && shell.isAlive() && devTouch != null) return true;
        prepararInjecao();
        return false;
    }

    private void derrubarInjecao() {
        shell = null;
        escritor = null;
        slotDe.clear();
        for (int i = 0; i < slotUsado.length; i++) slotUsado[i] = false;
        tocandoAgora = false;
    }

    // ---------- Shizuku: envio ----------
    private String ev(int tipo, int codigo, long valor) {
        return "sendevent " + devTouch + " " + tipo + " " + codigo + " " + valor + "\n";
    }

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

    private int proximoTrack() {
        trackAtual = trackAtual % 60000 + 1;
        return trackAtual;
    }

    // Converte a coordenada da tela (já com a origem da janela somada) para a do dispositivo de toque.
    private int[] paraToque(float sx, float sy) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float w = dm.widthPixels, h = dm.heightPixels;
        int rot = ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRotation();
        float tx, ty;
        switch (rot) {
            case Surface.ROTATION_90:
                tx = (1 - sy / h) * maxX;
                ty = sx / w * maxY;
                break;
            case Surface.ROTATION_180:
                tx = (1 - sx / w) * maxX;
                ty = (1 - sy / h) * maxY;
                break;
            case Surface.ROTATION_270:
                tx = sy / h * maxX;
                ty = (1 - sx / w) * maxY;
                break;
            default:
                tx = sx / w * maxX;
                ty = sy / h * maxY;
        }
        tx = Math.max(0, Math.min(maxX, tx));
        ty = Math.max(0, Math.min(maxY, ty));
        return new int[]{(int) tx, (int) ty};
    }

    // Um quadro: avança os tempos, levanta dedos que acabaram e manda só o que mudou.
    private void quadroInjecao() {
        for (Dedo d : dedos.values()) {
            if (d.restanteMs > 0) {
                d.restanteMs -= FRAME_MS;
                if (d.restanteMs <= 0) {
                    d.restanteMs = 0;
                    d.solto = true;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        boolean mudou = false;
        Iterator<Map.Entry<Integer, Dedo>> it = dedos.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Dedo> e = it.next();
            int chave = e.getKey();
            Dedo d = e.getValue();
            Integer slotObj = slotDe.get(chave);

            if (d.solto) {
                if (slotObj != null) {
                    int s = slotObj;
                    sb.append(ev(EV_ABS, ABS_MT_SLOT, s));
                    sb.append(ev(EV_ABS, ABS_MT_TRACKING_ID, 4294967295L));
                    slotUsado[s] = false;
                    slotDe.remove(chave);
                    mudou = true;
                }
                it.remove();
                continue;
            }

            if (slotObj == null) {
                int novo = alocarSlot();
                if (novo < 0) continue;
                slotDe.put(chave, novo);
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
                int[] t = paraToque(sx + origemX, sy + origemY);
                sb.append(ev(EV_ABS, ABS_MT_SLOT, novo));
                sb.append(ev(EV_ABS, ABS_MT_TRACKING_ID, proximoTrack()));
                sb.append(ev(EV_ABS, ABS_MT_TOUCH_MAJOR, 30));
                sb.append(ev(EV_ABS, ABS_MT_POSITION_X, t[0]));
                sb.append(ev(EV_ABS, ABS_MT_POSITION_Y, t[1]));
                d.px = sx;
                d.py = sy;
                mudou = true;
            } else if (d.x != d.px || d.y != d.py) {
                int s = slotObj;
                int[] t = paraToque(d.x + origemX, d.y + origemY);
                sb.append(ev(EV_ABS, ABS_MT_SLOT, s));
                sb.append(ev(EV_ABS, ABS_MT_POSITION_X, t[0]));
                sb.append(ev(EV_ABS, ABS_MT_POSITION_Y, t[1]));
                d.px = d.x;
                d.py = d.y;
                mudou = true;
            }
        }

        boolean agora = !slotDe.isEmpty();
        if (agora != tocandoAgora) {
            tocandoAgora = agora;
            sb.append(ev(EV_KEY, BTN_TOUCH, agora ? 1 : 0));
            mudou = true;
        }
        if (mudou) {
            sb.append(ev(EV_SYN, 0, 0));
            escrever(sb.toString());
        }
    }

    // Levanta todos os dedos na hora (ao fechar o mapeador, perder o Shizuku ou o serviço parar).
    private void liberarTudoInjecao() {
        if (devTouch == null || (!tocandoAgora && slotDe.isEmpty())) return;
        StringBuilder sb = new StringBuilder();
        for (Integer s : slotDe.values()) {
            sb.append(ev(EV_ABS, ABS_MT_SLOT, s));
            sb.append(ev(EV_ABS, ABS_MT_TRACKING_ID, 4294967295L));
        }
        sb.append(ev(EV_KEY, BTN_TOUCH, 0));
        sb.append(ev(EV_SYN, 0, 0));
        escrever(sb.toString());
        slotDe.clear();
        for (int i = 0; i < slotUsado.length; i++) slotUsado[i] = false;
        tocandoAgora = false;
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
            if (!dedos.isEmpty()) adiarTick(FRAME_MS);
            return;
        }
        if (dedos.isEmpty()) return;
        if (emVoo >= maxVoo()) {
            adiarTick(5);
            return;
        }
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

    // ---------- Overlay e ciclo de vida ----------
    public void abrirOverlay(String pacote) {
        pacoteAberto = pacote;
        handler.post(() -> {
            fecharOverlay();
            prepararInjecao();
            overlay = new MapeadorOverlay(this, pacote);
            overlay.mostrar();
        });
    }

    public void fecharOverlay() {
        soltarVista();
        modoCamera = false;
        liberarTudoInjecao();
        dedos.clear();
        if (overlay != null) {
            overlay.remover();
            overlay = null;
        }
    }

    private static final int ID_VISTA_BASE = 3000000;
    private int idVista = ID_VISTA_BASE;
    private boolean vistaEmCurso = false;
    private boolean modoCamera = false;
    private float vistaOx, vistaOy, vistaX, vistaY;

    private void iniciarVista(String v) {
        String[] p = v.split("\\|");
        if (p.length < 2) return;
        try {
            vistaOx = Float.parseFloat(p[0]);
            vistaOy = Float.parseFloat(p[1]);
        } catch (Exception e) { return; }
        vistaX = vistaOx;
        vistaY = vistaOy;
        idVista++;
        Dedo d = new Dedo(vistaOx, vistaOy);
        d.esperando = true;
        d.alvoX = vistaOx;
        d.alvoY = vistaOy;
        dedos.put(idVista, d);
        vistaEmCurso = true;
        agendarTick();
    }

    private void soltarVista() {
        Dedo d = dedos.get(idVista);
        if (d != null) {
            d.solto = true;
            agendarTick();
        }
        vistaEmCurso = false;
    }

    void mouseMovido(int dx, int dy) {
        if (!modoCamera) return;
        String v = prefs.getString("vista", null);
        if (v == null) return;
        if (!vistaEmCurso) iniciarVista(v);
        if (!vistaEmCurso) return;
        float kx = prefs.getInt("vista_sensx", 100) / 100f;
        float ky = prefs.getInt("vista_sensy", 100) / 100f;
        float nx = vistaX + dx * kx;
        float ny = vistaY + dy * ky;
        float raio = 110 * getResources().getDisplayMetrics().density;
        if (Math.hypot(nx - vistaOx, ny - vistaOy) > raio) {
            soltarVista();
            iniciarVista(v);
            return;
        }
        vistaX = nx;
        vistaY = ny;
        Dedo d = dedos.get(idVista);
        if (d == null) return;
        if (d.esperando) {
            d.alvoX = vistaX;
            d.alvoY = vistaY;
        } else {
            d.x = vistaX;
            d.y = vistaY;
        }
        d.solto = false;
        agendarTick();
    }

    void alternarSuspensao() {
        modoCamera = !modoCamera;
        if (!modoCamera) soltarVista();
        if (overlay != null) overlay.modoCamera(modoCamera);
    }

    void mouseBotao(String nome, boolean baixo) {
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

    @Override
    public void onAccessibilityEvent(AccessibilityEvent evento) {
        if (overlay == null || evento.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence janela = evento.getPackageName();
        if (janela == null) return;
        String pkg = janela.toString();
        if (pkg.equals(pacoteAberto) || pkg.equals(getPackageName())) return;
        if (pkg.contains("systemui") || pkg.contains("inputmethod") || pkg.contains("keyboard")) return;
        fecharOverlay();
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
