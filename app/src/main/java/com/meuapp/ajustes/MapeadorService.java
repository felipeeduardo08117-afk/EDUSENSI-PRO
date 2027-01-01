package com.meuapp.ajustes;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Path;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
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

// Mapeador: transforma teclado e mouse em toques.
// Usa o Shizuku (vários dedos) sempre que ele estiver ligado; sem ele, cai no básico da acessibilidade.
public class MapeadorService extends AccessibilityService {

    static MapeadorService ativo;

    // onde a janela do mapeador começa na tela (quase sempre 0,0)
    static float origemX = 0, origemY = 0;

    SharedPreferences prefs;
    Mapa mapa = new Mapa();
    String pacote;
    int slot = 1;

    private MapeadorOverlay overlay;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ---------- dedos na tela ----------
    private static class Dedo {
        float x, y;
        float x0, y0;        // onde desceu
        long inicio;         // quando desceu na tela
        long fim;            // 0 = fica até soltar
        boolean solto;
        int slot = -1;
        int evitarSlot = -1;
    }

    private final LinkedHashMap<Integer, Dedo> dedos = new LinkedHashMap<>();
    private int proximoId = 1;
    private final boolean[] slotUsado = new boolean[10];
    private final long[] slotLivreDesde = new long[10];
    private final Runnable relogio = this::quadro;

    // ---------- estado das teclas ----------
    private final HashMap<Mapa.Botao, Integer> preso = new HashMap<>();
    private final HashMap<Mapa.Botao, Runnable> agendados = new HashMap<>();
    private final ArrayList<Mapa.Botao> precisos = new ArrayList<>();
    private final HashMap<Mapa.Botao, Long> miraDesde = new HashMap<>();   // quando a tecla desceu
    private final ArrayList<Mapa.Botao> miraAberta = new ArrayList<>();
    private final HashMap<Mapa.Botao, Long> apertadoEm = new HashMap<>();
    private final HashMap<Mapa.Botao, Runnable> soltando = new HashMap<>();   // soltura à espera do delay
    private final HashMap<Mapa.Botao, Integer> ultimoDedo = new HashMap<>();

    private final HashMap<Mapa.Botao, Runnable> toquesAoSoltar = new HashMap<>();
    // aceleração do mouse (peso): movimento rápido que ainda falta entregar
    private static final long PASSO_PESO = 8;      // ms
    private static final int PAUSA_TROCA = 12;     // cerca de um quadro do jogo
    private float pesoX, pesoY;
    private long ultimoPeso;
    private boolean pesoMarcado;
    private final Runnable liberarPeso = this::entregarPeso;

    // limite de envios do mouse por segundo (Hz); o movimento é somado, nada se perde
    private float pendX, pendY;
    private long ultimoEnvio;
    private boolean envioMarcado;
    private final Runnable despejar = this::despejarMouse;
    private final boolean[] joyApertado = new boolean[4];
    private boolean joyCorrendo, joyDevagar;
    private int dedoJoy = 0, dedoVista = 0, dedoSeta = 0;
    private float restoVistaX, restoVistaY;
    // troca do dedo da vista em etapas, para o jogo enxergar cada uma num quadro dele
    private static final int LIVRE = 0, LEVANTAR = 1, DESCER = 2, VOLTAR = 3;
    private int faseVista = LIVRE;
    private float guardaX, guardaY;               // movimento que chegou durante a troca
    private int ultimoSlotVista = -1;
    private final Runnable etapa = this::etapaVista;
    private boolean mira = false;       // false = seta na tela; true = mouse controla a vista

    // ---------- injetor ----------
    private volatile BufferedWriter escritor;
    private volatile Process shell;
    private volatile boolean preparando = false;
    private long ultimaTentativa = 0;
    private String ultimoQuadro = "F 0";
    private final ExecutorService fila = Executors.newSingleThreadExecutor();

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

    boolean motorTurbo() {
        return Nucleo.pronto();
    }

    Point tela() {
        Point p = new Point();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealSize(p);
        return p;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    boolean mira() {
        return mira;
    }

    // ---------- abrir / fechar ----------
    void abrirOverlay(String p) {
        handler.post(() -> {
            fecharOverlay();
            pacote = p;
            slot = prefs.getInt("slot_" + p, 1);
            mapa = Mapa.carregar(prefs, p, slot);
            if (motorTurbo()) prepararInjetor();
            overlay = new MapeadorOverlay(this);
            overlay.mostrar();
        });
    }

    void fecharOverlay() {
        soltarTudo();
        mira = false;
        if (overlay != null) {
            overlay.remover();
            overlay = null;
        }
        desligarInjetor();
    }

    void trocarPerfil(int novo) {
        soltarTudo();
        slot = novo;
        prefs.edit().putInt("slot_" + pacote, novo).apply();
        mapa = Mapa.carregar(prefs, pacote, novo);
    }

    // lista de perfis do jogo atual
    List<Integer> perfis() {
        List<Integer> l = new ArrayList<>();
        String salvos = prefs.getString("perfis_" + pacote, "");
        for (String n : salvos.split(",")) {
            if (n.length() > 0) l.add(Integer.parseInt(n));
        }
        if (l.isEmpty()) {
            for (int i = 1; i <= 3; i++) {
                if (i == slot || prefs.getString("mapa_" + pacote + "_" + i, null) != null) l.add(i);
            }
            if (!l.contains(slot)) l.add(slot);
            gravarPerfis(l);
        }
        return l;
    }

    private void gravarPerfis(List<Integer> l) {
        StringBuilder s = new StringBuilder();
        for (int n : l) s.append(n).append(',');
        prefs.edit().putString("perfis_" + pacote, s.toString()).apply();
    }

    // cria um perfil vazio e já passa a usar
    void criarPerfil() {
        salvar();
        List<Integer> l = perfis();
        int novo = 1;
        for (int n : l) novo = Math.max(novo, n + 1);
        l.add(novo);
        gravarPerfis(l);
        prefs.edit().remove("mapa_" + pacote + "_" + novo).apply();
        trocarPerfil(novo);
    }

    void apagarPerfil(int n) {
        List<Integer> l = perfis();
        l.remove(Integer.valueOf(n));
        prefs.edit().remove("mapa_" + pacote + "_" + n).apply();
        if (l.isEmpty()) l.add(1);
        gravarPerfis(l);
        if (slot == n) trocarPerfil(l.get(0));
    }

    void salvar() {
        if (pacote != null) mapa.salvar(prefs, pacote, slot);
    }

    // Levanta todos os dedos e esquece as teclas apertadas (evita tecla "grudada")
    void soltarTudo() {
        cancelarCalibracao();
        for (Runnable r : agendados.values()) handler.removeCallbacks(r);
        agendados.clear();
        preso.clear();
        precisos.clear();
        miraDesde.clear();
        miraAberta.clear();
        for (Runnable r : soltando.values()) handler.removeCallbacks(r);
        soltando.clear();
        for (Runnable r : toquesAoSoltar.values()) handler.removeCallbacks(r);
        toquesAoSoltar.clear();
        apertadoEm.clear();
        ultimoDedo.clear();
        limparMouse();
        for (int i = 0; i < 4; i++) joyApertado[i] = false;
        joyCorrendo = joyDevagar = false;
        dedoJoy = dedoVista = dedoSeta = 0;
        limparVista();
        for (Dedo d : dedos.values()) d.solto = true;
        quadro();
    }

    // ---------- teclado ----------
    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (overlay == null) return false;
        int k = e.getKeyCode();
        boolean baixo = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_HOME || k == KeyEvent.KEYCODE_VOLUME_UP
                || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_POWER) return false;

        if (overlay.esperandoTecla()) {
            if (baixo && e.getRepeatCount() == 0) {
                if (k == KeyEvent.KEYCODE_ESCAPE) overlay.cancelarEscolha();
                else overlay.teclaEscolhida(k);
            }
            return true;
        }
        if (calibrando) {   // qualquer tecla cancela a calibração
            if (baixo && e.getRepeatCount() == 0) {
                soltarTudo();
                overlay.avisar("Calibração cancelada");
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_F1) {
            if (baixo && e.getRepeatCount() == 0) overlay.alternarIcone();
            return true;
        }
        return entrada(k, baixo, e.getRepeatCount() > 0);
    }

    // Teclas e botões do mouse passam todos por aqui
    boolean entrada(int k, boolean baixo, boolean repetida) {
        if (overlay == null || overlay.editando()) return false;

        if (k == prefs.getInt("tecla_suspender", KeyEvent.KEYCODE_GRAVE)) {
            if (!repetida) {
                if (prefs.getBoolean("suspender_segurando", false)) definirMira(baixo);
                else if (baixo) definirMira(!mira);
            }
            return true;
        }
        if (k == prefs.getInt("tecla_esconder", KeyEvent.KEYCODE_F2)) {
            if (baixo && !repetida) {
                soltarTudo();
                overlay.alternarHud();
            }
            return true;
        }
        if (overlay.hudEscondido()) return false;
        if (joystick(k, baixo)) return true;

        boolean achou = false;
        for (Mapa.Botao b : mapa.botoes) {
            if (b.tecla != k) continue;
            achou = true;
            if (repetida) continue;
            if (baixo) apertar(b);
            else largar(b);
        }
        return achou;
    }

    void definirMira(boolean on) {
        if (mira == on) return;
        // troca de modo: solta o que o mouse estava segurando
        soltar(dedoVista);
        dedoVista = 0;
        soltar(dedoSeta);
        dedoSeta = 0;
        List<Mapa.Botao> doMouse = new ArrayList<>();
        for (Mapa.Botao b : preso.keySet()) {
            if (b.tecla >= Mapa.MOUSE_E) doMouse.add(b);
        }
        for (Mapa.Botao b : doMouse) {
            soltar(preso.remove(b));
            precisos.remove(b);
        }
        mira = on;
        limparMouse();
        limparVista();
        quadro();
        if (overlay != null) overlay.modoMira(on);
    }

    // ---------- botões ----------
    private void apertar(Mapa.Botao b) {
        Point t = tela();
        float x = b.x * t.x, y = b.y * t.y;
        // só os tipos que "seguram" cancelam o anterior: toques rápidos com delay não se perdem
        if (b.tipo.equals("segurar") || b.tipo.equals("habilidade") || b.tipo.equals("turbo")) cancelar(b);
        apertadoEm.put(b, SystemClock.uptimeMillis());
        if (b.tipo.equals("mira")) {
            miraDesde.put(b, SystemClock.uptimeMillis());
            trocarMira(b);
        } else if (b.precisao != 100 && !b.tipo.equals("alternar") && !precisos.contains(b)) {
            precisos.add(b);
        }

        // motor básico não sabe segurar o dedo: vira um toque longo
        if (!motorTurbo() && (b.tipo.equals("segurar") || b.tipo.equals("alternar")
                || b.tipo.equals("habilidade"))) {
            gesto(x, y, x, y, Math.max(400, b.duracao));
            return;
        }

        Runnable acao;
        switch (b.tipo) {
            case "segurar":
            case "habilidade":
                acao = () -> {
                    soltar(preso.remove(b));
                    // o toque anterior deste botão ainda está na tela: levanta antes
                    Integer antes = ultimoDedo.get(b);
                    if (antes != null && dedos.containsKey(antes)) {
                        soltar(antes);
                        quadro();
                    }
                    int novo = descer(x, y, 0);
                    preso.put(b, novo);
                    ultimoDedo.put(b, novo);
                    if (acompanhaMouse(b) || b.tipo.equals("habilidade")) {
                        // este dedo passa a girar a câmera: o da vista sai enquanto ele estiver apertado
                        soltar(dedoVista);
                        dedoVista = 0;
                        limparVista();
                    }
                    quadro();
                };
                break;
            case "alternar":
                acao = () -> {
                    if (preso.containsKey(b)) {
                        soltar(preso.remove(b));
                        precisos.remove(b);
                    } else {
                        preso.put(b, descer(x, y, 0));
                        if (b.precisao != 100) precisos.add(b);
                    }
                    quadro();
                };
                break;
            case "turbo":
                acao = new Runnable() {
                    @Override
                    public void run() {
                        tocar(x, y, Math.min(b.duracao, b.intervalo - 17));
                        agendados.put(b, this);
                        handler.postDelayed(this, b.intervalo);
                    }
                };
                break;
            case "duplo":
                acao = () -> {
                    int dur = Math.max(35, b.duracao);
                    tocar(x, y, dur);
                    handler.postDelayed(() -> tocar(x, y, dur), dur + b.intervalo);
                };
                break;
            case "deslizar":
                acao = () -> deslizar(x, y, b.direcao, dp(b.distancia), Math.max(60, b.duracao));
                break;
            case "soltar":
                return;
            default:
                acao = () -> tocar(x, y, b.duracao);
        }
        agendados.put(b, acao);
        // sem atraso, o toque sai na mesma hora: um clique rápido não se perde e segurar não tem intervalo
        if (b.atraso <= 0) acao.run();
        else handler.postDelayed(acao, b.atraso);
    }

    private void largar(Mapa.Botao b) {
        agendarToqueAoSoltar(b);
        if (b.tipo.equals("mira")) {
            largarMira(b);
            return;
        }
        if (!b.tipo.equals("alternar")) precisos.remove(b);
        if (b.tipo.equals("turbo")) cancelar(b);
        if (b.tipo.equals("segurar") || b.tipo.equals("habilidade")) {
            Runnable soltura = () -> {
                soltando.remove(b);
                agendados.remove(b);
                soltarComMinimo(preso.remove(b), b.duracao);
                quadro();
            };
            // soltou antes do delay acabar: o toque ainda acontece, e solta logo depois
            Long desde = apertadoEm.get(b);
            long falta = desde == null ? 0 : b.atraso - (SystemClock.uptimeMillis() - desde);
            if (falta > 0) {
                soltando.put(b, soltura);
                handler.postDelayed(soltura, falta + 1);
            } else {
                soltura.run();
            }
        } else if (b.tipo.equals("soltar")) {
            Point t = tela();
            Runnable toque = () -> tocar(b.x * t.x, b.y * t.y, b.duracao);
            if (b.atraso <= 0) toque.run();
            else handler.postDelayed(toque, b.atraso);
        }
    }

    // opção "Tocar ao soltar": um toque a mais quando a tecla sobe
    private void agendarToqueAoSoltar(Mapa.Botao b) {
        Long desde = apertadoEm.get(b);
        if (!b.aoSoltar || b.tipo.equals("soltar") || desde == null) return;
        // espera o toque do aperto sair da tela, para o jogo ver dois toques separados
        long fimDoAperto = desde + b.atraso + Math.max(50, b.duracao) + 30;
        if (b.tipo.equals("mira")) fimDoAperto += Math.max(30, b.duracao) + 50;
        long espera = Math.max(b.soltarAtraso, fimDoAperto - SystemClock.uptimeMillis());
        Runnable antigo = toquesAoSoltar.remove(b);
        if (antigo != null) handler.removeCallbacks(antigo);
        Runnable toque = () -> {
            toquesAoSoltar.remove(b);
            Point t = tela();
            tocar(b.x * t.x, b.y * t.y, b.soltarDuracao);
        };
        toquesAoSoltar.put(b, toque);
        handler.postDelayed(toque, Math.max(0, espera));
    }

    // cada toque no botão abre ou fecha a mira: a sensibilidade reduzida acompanha
    private void trocarMira(Mapa.Botao b) {
        if (miraAberta.remove(b)) {
            precisos.remove(b);
        } else {
            miraAberta.add(b);
            if (b.precisao != 100) precisos.add(b);
        }
    }

    // Segurou: toca de novo para fechar. Clique rápido: a mira continua aberta.
    private void largarMira(Mapa.Botao b) {
        Long desde = miraDesde.remove(b);
        if (desde == null) return;
        long passou = SystemClock.uptimeMillis() - desde;
        if (passou < b.tempoMira) return;
        trocarMira(b);
        Point t = tela();
        // o jogo precisa ver dois toques separados
        long espera = Math.max(0, b.atraso + Math.max(16, b.duracao) + 50 - passou);
        Runnable fechar = () -> tocar(b.x * t.x, b.y * t.y, b.duracao);
        if (espera == 0) fechar.run();
        else handler.postDelayed(fechar, espera);
    }

    // Clique rápido num botão de segurar: o dedo fica o mínimo para o jogo enxergar o toque.
    // Quem segura a tecla não sente nada: solta na hora em que a tecla sobe.
    private void soltarComMinimo(Integer id, int minimo) {
        if (id == null) return;
        Dedo d = dedos.get(id);
        if (d == null) return;
        long fim = d.inicio + Math.max(50, minimo);
        if (SystemClock.uptimeMillis() >= fim) d.solto = true;
        else d.fim = fim;
    }

    private void cancelar(Mapa.Botao b) {
        Runnable r = agendados.remove(b);
        if (r != null) handler.removeCallbacks(r);
        Runnable s = soltando.remove(b);
        if (s != null) handler.removeCallbacks(s);
    }

    // ---------- analógico ----------
    private boolean joystick(int k, boolean baixo) {
        if (!mapa.joyLigado || k == 0) return false;
        int i = -1;
        for (int j = 0; j < 4; j++) {
            if (mapa.joyTeclas[j] == k) i = j;
        }
        if (i >= 0) joyApertado[i] = baixo;
        else if (k == mapa.joyCorrer) joyCorrendo = baixo;
        else if (k == mapa.joyAndar) joyDevagar = baixo;
        else return false;
        atualizarJoy();
        // correr e andar continuam passando para os botões que usem a mesma tecla
        return i >= 0 || !temBotao(k);
    }

    private boolean temBotao(int k) {
        for (Mapa.Botao b : mapa.botoes) {
            if (b.tecla == k) return true;
        }
        return false;
    }

    private void atualizarJoy() {
        float dx = (joyApertado[3] ? 1 : 0) - (joyApertado[1] ? 1 : 0);
        float dy = (joyApertado[2] ? 1 : 0) - (joyApertado[0] ? 1 : 0);
        if (dx == 0 && dy == 0) {
            soltar(dedoJoy);
            dedoJoy = 0;
            quadro();
            return;
        }
        Point t = tela();
        float cx = mapa.joyX * t.x, cy = mapa.joyY * t.y;
        float raio = dp(Math.max(10, mapa.joyRaio + mapa.joyExtra));
        if (joyDevagar) raio *= mapa.joyForcaAndar / 100f;
        else if (joyCorrendo) raio *= mapa.joyForcaCorrer / 100f;
        float n = (float) Math.hypot(dx, dy);
        float tx = limitar(cx + dx / n * raio, 2, t.x - 2), ty = limitar(cy + dy / n * raio, 2, t.y - 2);
        if (dedoJoy == 0) {
            // nasce no centro e anda logo em seguida: o jogo reconhece como analógico
            dedoJoy = descer(cx, cy, 0);
            quadro();
        }
        mover(dedoJoy, tx, ty);
        quadro();
    }

    // ---------- mouse ----------
    // Movimento do mouse no modo mira
    void mouseMovido(float dx, float dy) {
        if (!mira || overlay == null || overlay.hudEscondido() || overlay.editando()) return;
        int hz = prefs.getInt("mouse_hz", 0);
        if (hz <= 0 || hz > 500) hz = 250;   // "sem limite" inunda e a vista anda em solavancos

        pendX += dx;
        pendY += dy;
        long intervalo = 1_000_000_000L / hz, passou = System.nanoTime() - ultimoEnvio;
        if (passou >= intervalo) {
            despejarMouse();
        } else if (!envioMarcado) {
            envioMarcado = true;
            handler.postDelayed(despejar, Math.max(1, (intervalo - passou + 999_999) / 1_000_000));
        }
    }

    private void despejarMouse() {
        handler.removeCallbacks(despejar);
        envioMarcado = false;
        float dx = pendX, dy = pendY;
        pendX = pendY = 0;
        ultimoEnvio = System.nanoTime();
        if ((dx == 0 && dy == 0) || !mira || overlay == null) return;
        if (prefs.getInt("peso_mouse", 0) <= 0) {
            moverVista(dx, dy);
            return;
        }
        pesoX += dx;
        pesoY += dy;
        if (!pesoMarcado) {
            if (SystemClock.uptimeMillis() - ultimoPeso >= PASSO_PESO) entregarPeso();
            else {
                pesoMarcado = true;
                handler.postDelayed(liberarPeso, PASSO_PESO);
            }
        }
    }

    // Movimento lento passa inteiro. O que passa do limite sai aos poucos: dá peso no puxão
    // rápido e depois entrega tudo. Para cima pesa o máximo; para os lados e para baixo, metade.
    private void entregarPeso() {
        pesoMarcado = false;
        ultimoPeso = SystemClock.uptimeMillis();
        if (!mira || overlay == null) {
            pesoX = pesoY = 0;
            return;
        }
        int nivel = Math.min(12, prefs.getInt("peso_mouse", 0));
        float dx = parte(pesoX, 15, nivel * 0.5f);
        float dy = parte(pesoY, 6, pesoY < 0 ? nivel : nivel * 0.5f);
        pesoX -= dx;
        pesoY -= dy;
        if (dx != 0 || dy != 0) moverVista(dx, dy);
        if (pesoX != 0 || pesoY != 0) {
            pesoMarcado = true;
            handler.postDelayed(liberarPeso, PASSO_PESO);
        }
    }

    private float parte(float falta, float livre, float forca) {
        float n = Math.abs(falta);
        if (n <= livre + 0.5f) return falta;
        return Math.signum(falta) * (livre + (n - livre) * (1f - forca / 14f));
    }

    private void limparMouse() {
        handler.removeCallbacks(despejar);
        envioMarcado = false;
        pendX = pendY = 0;
        handler.removeCallbacks(liberarPeso);
        pesoMarcado = false;
        pesoX = pesoY = 0;
    }

    // o botão esquerdo em "Segurar" sempre acompanha o mouse; outros, só se marcados
    private boolean acompanhaMouse(Mapa.Botao b) {
        return b.tipo.equals("segurar") && b.tecla == Mapa.MOUSE_E;
    }

    private void moverVista(float dx, float dy) {
        float kx = mapa.sensX / 500f, ky = mapa.sensY / 500f;
        int precisao = 100;
        for (Mapa.Botao b : precisos) precisao = Math.min(precisao, b.precisao);
        kx *= precisao / 100f;
        ky *= precisao / 100f;
        float mx = dx * kx, my = dy * ky;
        Point t = tela();

        // 1) habilidade: mira dentro do círculo do botão
        for (Map.Entry<Mapa.Botao, Integer> e : preso.entrySet()) {
            Mapa.Botao b = e.getKey();
            Dedo d = dedos.get(e.getValue());
            if (d == null || !b.tipo.equals("habilidade")) continue;
            float cx = b.x * t.x, cy = b.y * t.y, r = dp(b.distancia);
            float ox = d.x + mx - cx, oy = d.y + my - cy;
            float n = (float) Math.hypot(ox, oy);
            if (n > r) {
                ox = ox / n * r;
                oy = oy / n * r;
            }
            d.x = cx + ox;
            d.y = cy + oy;
            quadro();
            return;
        }
        // 2) botão de atirar segurado: o mouse arrasta o próprio dedo do tiro
        for (Map.Entry<Mapa.Botao, Integer> e : preso.entrySet()) {
            Mapa.Botao b = e.getKey();
            Dedo d = dedos.get(e.getValue());
            if (d == null || !acompanhaMouse(b)) continue;
            arrastar(d, mx, my);   // sem borda: o mesmo dedo segue para fora da tela
            quadro();
            return;
        }
        // 3) vista normal
        if (!mapa.vistaLigada) return;
        if (overlay != null) overlay.graficoMouse(mx, my);
        if (faseVista != LIVRE) {
            guardaX += mx;
            guardaY += my;
            return;
        }
        aplicarVista(mx, my);
    }

    // Como no GG Mouse Pro: o mesmo dedo segue para fora da tela, sem trocar.
    // Só o toque inicial precisa ser dentro dela.
    private void aplicarVista(float mx, float my) {
        Dedo d = dedos.get(dedoVista);
        if (d == null) {
            guardaX += mx;
            guardaY += my;
            faseVista = DESCER;
            etapaVista();
            return;
        }
        arrastar(d, mx, my);
        quadro();
    }

    // Curva medida na calibração: o giro por pixel do dedo cresce em linha reta
    // com a distância de onde ele desceu (giro = c * (r + CURVA_BASE)).
    // Valores em fração da largura da tela (2408 px no aparelho medido).
    private static final float CURVA_BASE = 0.035f;  // ~85 px
    private static final float CURVA_REF = 0.25f;    // ~600 px: onde o dedo anda 1 para 1
    private static final float PASSO_MAX = 0.01f;    // ~24 px por passo

    private void arrastar(Dedo d, float mx, float my) {
        Point t = tela();
        float largura = Math.max(t.x, t.y);
        float base = CURVA_BASE * largura;
        float ref = CURVA_REF * largura;
        float total = (float) Math.hypot(mx, my);
        if (total <= 0f) return;
        // divide o movimento: perto da vista a correção muda muito de um ponto ao outro
        int passos = (int) Math.ceil(total * (ref + base) / base / (PASSO_MAX * largura));
        passos = Math.max(1, Math.min(passos, 200));
        float px = mx / passos, py = my / passos;
        for (int i = 0; i < passos; i++) {
            float r = (float) Math.hypot(d.x - d.x0, d.y - d.y0);
            float k = (ref + base) / (r + base);
            // usa o ponto do meio do passo, para ida e volta darem o mesmo resultado
            float meio = (float) Math.hypot(d.x + px * k * 0.5f - d.x0, d.y + py * k * 0.5f - d.y0);
            k = (ref + base) / (meio + base);
            d.x += px * k;
            d.y += py * k;
        }
    }

    private void etapaVista() {
        handler.removeCallbacks(etapa);
        if (!mira || overlay == null || mapa == null) {
            limparVista();
            return;
        }
        Point t = tela();
        if (faseVista == LEVANTAR) {
            Dedo velho = dedos.get(dedoVista);
            if (velho != null) ultimoSlotVista = velho.slot;
            soltar(dedoVista);
            dedoVista = 0;
            quadro();
            faseVista = DESCER;
            handler.post(etapa);
        } else if (faseVista == DESCER) {
            float borda = dp(14);
            dedoVista = descer(limitar(mapa.vistaX * t.x, borda, t.x - borda),
                    limitar(mapa.vistaY * t.y, borda, t.y - borda), 0);
            Dedo novo = dedos.get(dedoVista);
            if (novo != null) novo.evitarSlot = ultimoSlotVista;
            quadro();
            faseVista = VOLTAR;
            // o jogo precisa de um quadro para ver o dedo novo antes de ele andar
            handler.postDelayed(etapa, PAUSA_TROCA);
        } else if (faseVista == VOLTAR) {
            // o movimento guardado entra em fatias, nunca de uma vez: despejar tudo
            // num quadro so e o "acelera do nada" que o jogo corta
            float n = (float) Math.hypot(guardaX, guardaY);
            if (n < 0.4f) {
                guardaX = guardaY = 0;
                faseVista = LIVRE;
                return;
            }
            // anti-congelamento: teto por fatia, o resto entra nas proximas.
            // A primeira fatia apos a troca vai um pouco mais macia (sensibilidade
            // pos-troca), para a camera nao dar solavanco ao trocar o dedo
            float fatia = Math.min(1f, dp(220) / n) * 0.92f;
            float mx = guardaX * fatia, my = guardaY * fatia;
            guardaX -= mx;
            guardaY -= my;
            boolean sobrou = Math.hypot(guardaX, guardaY) >= 0.4f;
            faseVista = LIVRE;
            aplicarVista(mx, my);
            if (sobrou && faseVista == LIVRE) {
                faseVista = VOLTAR;
                handler.post(etapa);
            }
        }
    }

    private void limparVista() {
        handler.removeCallbacks(etapa);
        faseVista = LIVRE;
        guardaX = guardaY = 0;
    }

    // Botão esquerdo com a seta na tela: toque no lugar da seta (segurar e arrastar funciona)
    void cliqueSeta(boolean baixo, float x, float y) {
        soltar(dedoSeta);
        dedoSeta = 0;
        if (baixo) {
            dedoSeta = descer(x, y, 0);
        }
        quadro();
    }

    void arrastarSeta(float x, float y) {
        if (dedoSeta == 0) return;
        mover(dedoSeta, x, y);
        quadro();
    }

    void rolarSeta(float x, float y, boolean paraCima) {
        deslizar(x, y, paraCima ? 1 : 0, dp(90), 90);
    }

    // ---------- calibração ----------
    // Move um dedo sozinho, em velocidade constante e SEM compensação, enquanto a tela é gravada.
    // O vídeo mostra quanto a câmera girou; o relatório diz onde o dedo estava em cada instante.
    private static final String PASTA_CAL = "/sdcard/Download/";
    private static final long CAL_ESPERA = 3000, CAL_TRECHO = 10000, CAL_PAUSA = 800;
    private static final float CAL_TELAS = 2.5f;    // até onde o dedo vai, em larguras de tela
    private static final float[][] CAL_ROTEIRO = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};
    private static final String[] CAL_NOMES = {"direita indo", "direita voltando",
            "esquerda indo", "esquerda voltando"};
    private boolean calibrando = false;
    private long calInicio;
    private int calDedo;
    private final StringBuilder calLog = new StringBuilder();
    private final Runnable calPasso = this::passoCalibracao;

    void calibrar() {
        if (!motorTurbo() || !mapa.vistaLigada) {
            overlay.avisar("Ligue o Shizuku e a Vista antes de calibrar");
            return;
        }
        soltarTudo();
        definirMira(false);
        Point t = tela();
        int alto = 720, largo = Math.round(t.x * (float) alto / t.y / 2f) * 2;
        long total = CAL_ESPERA + CAL_ROTEIRO.length * (CAL_TRECHO + CAL_PAUSA);
        comandoSolto("screenrecord --bit-rate 2500000 --size " + largo + "x" + alto
                + " --time-limit " + (total / 1000 + 2) + " " + PASTA_CAL + "edusense_calibracao.mp4");
        calLog.setLength(0);
        calLog.append("tela=").append(t.x).append('x').append(t.y)
                .append(" dp=").append(getResources().getDisplayMetrics().density)
                .append("\nvista=").append(mapa.vistaX * t.x).append(',').append(mapa.vistaY * t.y)
                .append(" sensX=").append(mapa.sensX).append(" sensY=").append(mapa.sensY)
                .append(" gravacao=").append(largo).append('x').append(alto)
                .append("\nt_ms;trecho;x;y\n");
        calibrando = true;
        calDedo = 0;
        calInicio = SystemClock.uptimeMillis();
        passoCalibracao();
    }

    private void passoCalibracao() {
        if (!calibrando || overlay == null) return;
        long ms = SystemClock.uptimeMillis() - calInicio;
        Point t = tela();
        float cx = mapa.vistaX * t.x, cy = mapa.vistaY * t.y;
        if (ms < CAL_ESPERA) {
            overlay.textoCalibracao("CAL " + ms + "  começa em " + ((CAL_ESPERA - ms) / 1000 + 1));
        } else {
            long andado = ms - CAL_ESPERA;
            int trecho = (int) (andado / (CAL_TRECHO + CAL_PAUSA));
            if (trecho >= CAL_ROTEIRO.length) {
                terminarCalibracao();
                return;
            }
            float f = Math.min(1f, (andado % (CAL_TRECHO + CAL_PAUSA)) / (float) CAL_TRECHO);
            float de = CAL_ROTEIRO[trecho][0], ate = CAL_ROTEIRO[trecho][1];
            float x = cx + (de + (ate - de) * f) * CAL_TELAS * t.x;
            if (calDedo == 0) calDedo = descer(cx, cy, 0);
            else mover(calDedo, x, cy);
            quadro();
            calLog.append(ms).append(';').append(trecho + 1).append(';')
                    .append(Math.round(x)).append(';').append(Math.round(cy)).append('\n');
            overlay.textoCalibracao("CAL " + ms + "  " + (trecho + 1) + "/4 " + CAL_NOMES[trecho]
                    + "  X " + Math.round(x));
        }
        handler.postDelayed(calPasso, 8);
    }

    private void terminarCalibracao() {
        calibrando = false;
        soltar(calDedo);
        calDedo = 0;
        quadro();
        salvarRelatorio();
        if (overlay != null) {
            overlay.textoCalibracao(null);
            overlay.avisar("Calibração salva na pasta Download");
        }
    }

    private void cancelarCalibracao() {
        if (!calibrando) return;
        calibrando = false;
        handler.removeCallbacks(calPasso);
        soltar(calDedo);
        calDedo = 0;
        comandoSolto("pkill -INT screenrecord");
        if (overlay != null) overlay.textoCalibracao(null);
    }

    private void salvarRelatorio() {
        final String texto = calLog.toString();
        new Thread(() -> {
            try {
                Process p = Nucleo.abrirProcesso("cat > " + PASTA_CAL + "edusense_calibracao.txt");
                try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()))) {
                    w.write(texto);
                }
                p.waitFor();
            } catch (Exception erro) {
                handler.post(() -> {
                    if (overlay != null) overlay.avisar("Não consegui salvar o relatório");
                });
            }
        }, "relatorio").start();
    }

    private void comandoSolto(String comando) {
        new Thread(() -> Nucleo.executar(comando), "comando").start();
    }

    // ---------- toques ----------
    private float limitar(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private int descer(float x, float y, long duracao) {
        Dedo d = new Dedo();
        d.inicio = SystemClock.uptimeMillis();
        d.x = d.x0 = x;
        d.y = d.y0 = y;
        if (duracao > 0) d.fim = SystemClock.uptimeMillis() + duracao;
        int id = proximoId++;
        dedos.put(id, d);
        return id;
    }

    private void mover(int id, float x, float y) {
        Dedo d = dedos.get(id);
        if (d != null) {
            d.x = x;
            d.y = y;
        }
    }

    private void soltar(Integer id) {
        if (id == null) return;
        Dedo d = dedos.get(id);
        if (d != null) d.solto = true;
    }

    private void tocar(float x, float y, long duracao) {
        duracao = Math.max(30, duracao);
        if (!motorTurbo()) {
            gesto(x, y, x, y, duracao);
            return;
        }
        descer(x, y, duracao);
        quadro();
    }

    // direção: 0 cima, 1 baixo, 2 esquerda, 3 direita
    private void deslizar(float x, float y, int direcao, float distancia, long duracao) {
        float fx = x + (direcao == 2 ? -distancia : direcao == 3 ? distancia : 0);
        float fy = y + (direcao == 0 ? -distancia : direcao == 1 ? distancia : 0);
        if (!motorTurbo()) {
            gesto(x, y, fx, fy, duracao);
            return;
        }
        final int id = descer(x, y, 0);
        quadro();
        final long inicio = SystemClock.uptimeMillis();
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (!dedos.containsKey(id)) return;
                float f = Math.min(1f, (SystemClock.uptimeMillis() - inicio) / (float) duracao);
                mover(id, x + (fx - x) * f, y + (fy - y) * f);
                quadro();
                if (f < 1f) {
                    handler.postDelayed(this, 8);
                } else {
                    soltar(id);
                    quadro();
                }
            }
        });
    }

    // Motor básico: um gesto por vez, pela acessibilidade
    private void gesto(float x, float y, float fx, float fy, long duracao) {
        Path p = new Path();
        p.moveTo(Math.max(0, x), Math.max(0, y));
        if (x != fx || y != fy) p.lineTo(Math.max(0, fx), Math.max(0, fy));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, duracao)))
                .build(), null, null);
    }

    private float cliqueX, cliqueY;
    private long cliqueInicio;

    // No motor básico o clique é enviado quando você solta (clique, toque longo ou arrasto)
    void cliqueSetaBasico(boolean baixo, float x, float y) {
        if (baixo) {
            cliqueX = x;
            cliqueY = y;
            cliqueInicio = SystemClock.uptimeMillis();
        } else {
            gesto(cliqueX, cliqueY, x, y, Math.min(1500, SystemClock.uptimeMillis() - cliqueInicio + 30));
        }
    }

    // Manda o estado de todos os dedos. Só agenda o relógio se algum toque tiver hora para acabar.
    private void quadro() {
        handler.removeCallbacks(relogio);
        if (overlay != null) {
            Dedo vista = dedos.get(dedoVista);
            if (vista == null || vista.solto) overlay.graficoDedo(0, 0, 0);
            else overlay.graficoDedo(dedoVista, vista.x + origemX, vista.y + origemY);
        }
        if (dedos.isEmpty()) return;
        long agora = SystemClock.uptimeMillis();
        long proximo = Long.MAX_VALUE;
        for (Dedo d : dedos.values()) {
            if (d.fim > 0 && agora >= d.fim) d.solto = true;
        }
        StringBuilder corpo = new StringBuilder();
        List<Integer> liberar = new ArrayList<>();
        int n = 0;
        Iterator<Dedo> it = dedos.values().iterator();
        while (it.hasNext()) {
            Dedo d = it.next();
            if (d.solto) {
                if (d.slot >= 0) liberar.add(d.slot);
                it.remove();
                continue;
            }
            if (d.slot < 0) {
                // usa o número que está livre há mais tempo: o jogo não confunde o dedo novo
                // com um toque que acabou de sair (botão virando vista e vice-versa)
                int melhor = -1;
                for (int i = 0; i < slotUsado.length; i++) {
                    if (slotUsado[i] || i == d.evitarSlot) continue;
                    if (melhor < 0 || slotLivreDesde[i] < slotLivreDesde[melhor]) melhor = i;
                }
                if (melhor < 0 && d.evitarSlot >= 0 && !slotUsado[d.evitarSlot]) melhor = d.evitarSlot;
                if (melhor < 0) continue;
                slotUsado[melhor] = true;
                d.slot = melhor;
            }
            if (d.fim > 0) proximo = Math.min(proximo, d.fim);
            corpo.append(' ').append(d.slot).append(' ').append(d.x + origemX).append(' ').append(d.y + origemY);
            n++;
        }
        // o número só é liberado depois do quadro, para o dedo novo não repetir o do que saiu
        for (int s : liberar) {
            slotUsado[s] = false;
            slotLivreDesde[s] = System.nanoTime();
        }
        String q = "F " + n + corpo;
        if (!q.equals(ultimoQuadro) && escrever(q + "\n")) ultimoQuadro = q;
        if (proximo != Long.MAX_VALUE) handler.postDelayed(relogio, Math.max(1, proximo - agora));
    }

    // ---------- injetor (Shizuku) ----------
    private void prepararInjetor() {
        long agora = SystemClock.uptimeMillis();
        if (escritor != null || preparando || agora - ultimaTentativa < 2000) return;
        ultimaTentativa = agora;
        preparando = true;
        final String apk = getApplicationInfo().sourceDir;
        new Thread(() -> {
            try {
                if (Nucleo.pronto()) {
                    Process p = Nucleo.abrirProcesso(
                            "CLASSPATH=" + apk + " app_process /system/bin com.meuapp.ajustes.InjetorToque");
                    shell = p;
                    escritor = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
                }
            } catch (Exception erro) {
                escritor = null;
            } finally {
                preparando = false;
            }
        }, "injetor").start();
    }

    private boolean escrever(final String s) {
        final BufferedWriter w = escritor;
        if (w == null) {
            if (overlay != null && motorTurbo()) prepararInjetor();
            return false;
        }
        fila.execute(() -> {
            try {
                w.write(s);
                w.flush();
            } catch (IOException erro) {
                // caiu: o próximo toque abre de novo
                escritor = null;
                handler.post(() -> ultimoQuadro = "F 0");
            }
        });
        return true;
    }

    private void desligarInjetor() {
        final BufferedWriter w = escritor;
        final Process p = shell;
        escritor = null;
        shell = null;
        ultimoQuadro = "F 0";
        ultimaTentativa = 0;
        for (int i = 0; i < slotUsado.length; i++) slotUsado[i] = false;
        dedos.clear();
        if (w == null) return;
        fila.execute(() -> {
            try {
                w.write("F 0\n");
                w.close();   // o injetor termina sozinho: nada fica rodando depois do jogo
                if (p != null) p.waitFor();
            } catch (Exception ignorado) {
            }
        });
    }

    // ---------- abrir e fechar junto com o jogo ----------
    private final Runnable fecharDepois = this::fecharOverlay;

    private boolean ehTelaInicial(String p) {
        ResolveInfo r = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
        return r != null && r.activityInfo != null && p.equals(r.activityInfo.packageName);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        if (prefs == null || ev.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || ev.getPackageName() == null) return;
        String p = ev.getPackageName().toString();
        if (overlay == null) {
            // abre sozinho quando um jogo marcado para isso aparece
            if (prefs.getBoolean("auto_" + p, false)) abrirOverlay(p);
            return;
        }
        if (p.equals(pacote)) {
            handler.removeCallbacks(fecharDepois);
            return;
        }
        boolean nossaTela = p.equals(getPackageName())
                && String.valueOf(ev.getClassName()).endsWith("MainActivity");
        if (nossaTela || ehTelaInicial(p)) {
            handler.removeCallbacks(fecharDepois);
            handler.postDelayed(fecharDepois, 900);
        } else if (!p.equals(getPackageName()) && !p.contains("systemui") && !p.contains("inputmethod")
                && !p.contains("honeyboard") && getPackageManager().getLaunchIntentForPackage(p) != null) {
            // outro app na frente por mais de 4 s (aviso ou pop-up rápido não fecha)
            handler.removeCallbacks(fecharDepois);
            handler.postDelayed(fecharDepois, 4000);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (overlay != null) {
            soltarTudo();
            handler.postDelayed(() -> {
                if (overlay != null) overlay.reposicionar();
            }, 250);
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        fecharOverlay();
        ativo = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() {
        soltarTudo();
    }
}
