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
import java.util.ArrayDeque;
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
        long inicio;         // quando desceu na tela
        long fim;            // 0 = fica até soltar
        boolean solto;
        int slot = -1;
        int evitarSlot = -1;   // não reusar o slot do dedo que acabou de levantar (troca da vista)
    }

    private final LinkedHashMap<Integer, Dedo> dedos = new LinkedHashMap<>();
    private int proximoId = 1;
    private final boolean[] slotUsado = new boolean[10];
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
    private static final long QUADRO_JOGO = 12;   // ms: tempo mínimo p/ o jogo ver levantar e descer como eventos separados
    private int faseVista = LIVRE;
    private float guardaX, guardaY;               // movimento que chegou durante a troca
    private int ultimoSlotVista = -1;
    // Área da vista em volta do ponto fixo (vistaX/vistaY), como nos mapeadores atuais:
    // o dedo NÃO usa a tela inteira (não cruza joystick/botões nem a borda do sistema).
    // Aumente para trocar menos vezes; diminua se o dedo alcançar algum botão do jogo.
    private static final float VISTA_MEIA_LARGURA = 0.44f;  // fração da largura da tela
    private static final float VISTA_MEIA_ALTURA = 0.42f;   // fração da altura da tela
    // Ao trocar, o dedo renasce do lado OPOSTO ao movimento (não no centro):
    // isso quase dobra o caminho até a próxima troca num giro de 360°.
    private static final float VISTA_RETORNO = 0.80f;       // fração da meia-área
    // Dedo de atirar que segue a mira (ex.: botão esquerdo no Free Fire: o mesmo
    // dedo atira E gira a câmera). Mesmo motor da vista, com uma diferença: ao
    // trocar, ele tem que renascer EM CIMA do botão de atirar, senão para de atirar.
    // Por isso ele renasce na borda do botão do lado oposto ao movimento: continua
    // atirando e ganha o caminho extra até a outra borda. Se no seu jogo ele parar
    // de atirar na troca, diminua este valor; se o botão for grande, pode aumentar.
    private static final float SEGUE_RAIO_ENTRADA_DP = 26f;
    private static final int SEGUE_LIVRE = 0, SEGUE_DESCER = 1, SEGUE_VOLTAR = 2;
    private int faseSegue = SEGUE_LIVRE;
    private float guardaSegueX, guardaSegueY;
    private Mapa.Botao botaoSegue;
    private int ultimoSlotSegue = -1;
    private final Runnable etapaSegue = this::etapaSegue;
    // Anti-congelamento da vista (o GG Mouse tem um modo específico disso pro
    // Free Fire): delta gigante num quadro só faz o jogo cortar/congelar a vista,
    // então movimento acima do teto entra em fatias a cada 8ms, na ordem, sem
    // perder nada. E um dedo de vista arrastando por tempo/distância demais sem
    // levantar também congela: ele troca sozinho antes disso (auto-release).
    private static final float VISTA_DELTA_MAX_DP = 220f;
    private static final long VISTA_AUTO_RELEASE_MS = 8000;
    private float filaMovX, filaMovY;
    private boolean drenandoMov = false;
    private final Runnable drenarMov = this::drenarMovimento;
    private long vistaDesde = 0;
    private int dedoVistaAntigo = 0;   // handoff: dedo velho ainda na tela enquanto o novo desce
    private int dedoSegueAntigo = 0;
    private float vistaDistancia = 0;
    private final Runnable etapa = this::etapaVista;
    private final Runnable descansar = this::recentrarVista;
    private boolean mira = false;       // false = seta na tela; true = mouse controla a vista

    // ---------- injetor ----------
    private volatile BufferedWriter escritor;
    private volatile Process shell;
    private volatile boolean preparando = false;
    private long ultimaTentativa = 0;
    private String ultimoQuadro = "F 0";
    private String ultimaAssinatura = "";
    // Caixa de saída do injetor: quadro só de movimento pode ser substituído pelo
    // mais novo (mouse a 500/1000Hz não vira fila atrasada que depois "acelera");
    // quadro em que dedo desce/levanta é obrigatório e nunca é descartado.
    private final ArrayDeque<String[]> saida = new ArrayDeque<>();   // {texto, "1"=obrigatório}
    private boolean drenando = false;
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
        for (Runnable r : agendados.values()) handler.removeCallbacks(r);
        agendados.clear();
        preso.clear();
        precisos.clear();
        miraDesde.clear();
        miraAberta.clear();
        for (Runnable r : soltando.values()) handler.removeCallbacks(r);
        soltando.clear();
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
                    // O dedo da vista FICA na tela junto com o de atirar/habilidade:
                    // levantar um ao apertar o outro é o que fazia a vista cancelar
                    // atirando. Quem move a tela é decidido em aplicarMovimento.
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
                // soltou no meio de uma troca do dedo de atirar: cancela a troca
                if (b == botaoSegue) {
                    handler.removeCallbacks(etapaSegue);
                    if (dedoSegueAntigo != 0) soltar(dedoSegueAntigo);
                    dedoSegueAntigo = 0;
                    faseSegue = SEGUE_LIVRE;
                    guardaSegueX = guardaSegueY = 0;
                    botaoSegue = null;
                }
                soltarComMinimo(preso.remove(b), b.duracao);
                quadro();
                // era o dedo que estava girando a tela: a vista volta já, pronta
                if (b.segueMira || b.tipo.equals("habilidade")) restaurarVista();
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
        if (hz <= 0) {
            moverVista(dx, dy);
            return;
        }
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
        if ((dx != 0 || dy != 0) && mira && overlay != null) moverVista(dx, dy);
    }

    private void limparMouse() {
        handler.removeCallbacks(despejar);
        envioMarcado = false;
        pendX = pendY = 0;
    }

    private void moverVista(float dx, float dy) {
        // Sensibilidade linear e crua (sem curva de aceleração): sens 500 = 1px do mouse = 1px do dedo.
        // É assim que GG Mouse/Panda/MSI/BlueStacks se comportam; aceleração é o que destrói a precisão.
        float kx = mapa.sensX / 500f, ky = mapa.sensY / 500f * (mapa.inverterY ? -1 : 1);
        // Só a redução MAIS forte vale. Antes elas multiplicavam entre si (mira + habilidade
        // apertados juntos derrubavam a sensibilidade de repente, sem o usuário mudar nada).
        int precisao = 100;
        for (Mapa.Botao b : precisos) precisao = Math.min(precisao, b.precisao);
        kx *= precisao / 100f;
        ky *= precisao / 100f;
        float mx = dx * kx, my = dy * ky;
        // habilidade mira dentro do círculo do botão e já é limitada por ele: direto
        for (Mapa.Botao b : preso.keySet()) {
            if (b.tipo.equals("habilidade")) {
                aplicarMovimento(mx, my);
                return;
            }
        }
        // resto entra na fila anti-congelamento: fatias de até VISTA_DELTA_MAX_DP
        filaMovX += mx;
        filaMovY += my;
        if (!drenandoMov) drenarMovimento();
    }

    private void drenarMovimento() {
        handler.removeCallbacks(drenarMov);
        float n = (float) Math.hypot(filaMovX, filaMovY);
        if (n < 0.01f) {
            filaMovX = filaMovY = 0;
            drenandoMov = false;
            return;
        }
        float fatia = Math.min(1f, dp(VISTA_DELTA_MAX_DP) / n);
        float mx = filaMovX * fatia, my = filaMovY * fatia;
        filaMovX -= mx;
        filaMovY -= my;
        aplicarMovimento(mx, my);
        if (Math.hypot(filaMovX, filaMovY) >= 0.01f) {
            drenandoMov = true;
            handler.postDelayed(drenarMov, 8);
        } else {
            filaMovX = filaMovY = 0;
            drenandoMov = false;
        }
    }

    private void aplicarMovimento(float mx, float my) {
        Point t = tela();

        // dedo de atirar trocando de lugar: guarda o movimento, não cai na vista
        if (faseSegue != SEGUE_LIVRE) {
            guardaSegueX += mx;
            guardaSegueY += my;
            return;
        }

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
        // 2) botão de atirar segurado com "seguir a mira": o mesmo dedo atira e gira a tela
        for (Map.Entry<Mapa.Botao, Integer> e : preso.entrySet()) {
            Mapa.Botao b = e.getKey();
            Dedo d = dedos.get(e.getValue());
            if (d == null || !b.segueMira) continue;
            aplicarSegue(b, mx, my);
            return;
        }
        // 3) vista normal
        if (!mapa.vistaLigada) return;
        // Sem recentrar por tempo parado: troca só na borda da área. Recentrar
        // parado gerava troca à toa e a vista parava no meio do giro.
        if (overlay != null) overlay.graficoMouse(mx, my);
        // resto sub-pixel: movimento minúsculo acumula em vez de virar tremida/perda
        restoVistaX += mx;
        restoVistaY += my;
        if (Math.hypot(restoVistaX, restoVistaY) < 0.4f) return;
        mx = restoVistaX;
        my = restoVistaY;
        restoVistaX = restoVistaY = 0;
        if (faseVista != LIVRE) {
            guardaX += mx;
            guardaY += my;
            return;
        }
        aplicarVista(mx, my);
    }

    // ---------- dedo de atirar que segue a mira ----------
    // Área grande em volta do botão de atirar: o toque nasceu no botão, então o
    // jogo segue esse dedo para atirar+girar mesmo cruzando a tela. Só a margem
    // da borda do sistema fica de fora.
    private float[] areaSegue(Mapa.Botao b, Point t) {
        float margem = dp(14);
        float cx = b.x * t.x, cy = b.y * t.y;
        return new float[]{
                Math.max(margem, cx - t.x * 0.48f), Math.max(margem, cy - t.y * 0.42f),
                Math.min(t.x - margem, cx + t.x * 0.48f), Math.min(t.y - margem, cy + t.y * 0.42f)};
    }

    private void aplicarSegue(Mapa.Botao b, float mx, float my) {
        Dedo d = dedos.get(preso.get(b));
        if (d == null) {
            guardaSegueX += mx;
            guardaSegueY += my;
            return;
        }
        Point t = tela();
        float[] a = areaSegue(b, t);
        float cabe = 1f;
        if (mx > 0) cabe = Math.min(cabe, (a[2] - d.x) / mx);
        if (mx < 0) cabe = Math.min(cabe, (a[0] - d.x) / mx);
        if (my > 0) cabe = Math.min(cabe, (a[3] - d.y) / my);
        if (my < 0) cabe = Math.min(cabe, (a[1] - d.y) / my);
        cabe = Math.max(0f, cabe);
        d.x += mx * cabe;
        d.y += my * cabe;
        quadro();
        if (cabe < 1f) {
            guardaSegueX += mx * (1f - cabe);
            guardaSegueY += my * (1f - cabe);
            iniciarTrocaSegue(b, d.slot);
        }
    }

    private void iniciarTrocaSegue(Mapa.Botao b, int slotAntigo) {
        // HANDOFF atirando: o dedo novo desce na borda do botão do lado oposto ao
        // movimento ENQUANTO o velho ainda está atirando; só depois o velho
        // levanta. Nunca fica zero dedo no botão, então o tiro não cancela e a
        // câmera não gira para trás.
        ultimoSlotSegue = slotAntigo;
        botaoSegue = b;
        Point t = tela();
        float cx = b.x * t.x, cy = b.y * t.y;
        float n = (float) Math.hypot(guardaSegueX, guardaSegueY);
        float px = cx, py = cy;
        if (n > 1f) {
            float r = dp(SEGUE_RAIO_ENTRADA_DP);
            px = cx - guardaSegueX / n * r;
            py = cy - guardaSegueY / n * r;
        }
        dedoSegueAntigo = preso.get(b) == null ? 0 : preso.get(b);
        int novo = descer(px, py, 0);
        Dedo nd = dedos.get(novo);
        if (nd != null) nd.evitarSlot = ultimoSlotSegue;
        preso.put(b, novo);
        ultimoDedo.put(b, novo);
        quadro();
        faseSegue = SEGUE_DESCER;   // nesta fase, o próximo passo é levantar o velho
        handler.removeCallbacks(etapaSegue);
        handler.postDelayed(etapaSegue, QUADRO_JOGO);
    }

    private void etapaSegue() {
        handler.removeCallbacks(etapaSegue);
        Mapa.Botao b = botaoSegue;
        if (!mira || b == null || !preso.containsKey(b)) {
            if (dedoSegueAntigo != 0) soltar(dedoSegueAntigo);
            dedoSegueAntigo = 0;
            faseSegue = SEGUE_LIVRE;
            guardaSegueX = guardaSegueY = 0;
            botaoSegue = null;
            quadro();
            return;
        }
        if (faseSegue == SEGUE_DESCER) {
            soltar(dedoSegueAntigo);
            dedoSegueAntigo = 0;
            quadro();
            faseSegue = SEGUE_VOLTAR;
            handler.postDelayed(etapaSegue, 8);
        } else if (faseSegue == SEGUE_VOLTAR) {
            // Movimento guardado durante a troca entra em fatias, igual à vista:
            // nada de despejar tudo num quadro só no meio do tiro.
            float n = (float) Math.hypot(guardaSegueX, guardaSegueY);
            if (n < 0.4f) {
                guardaSegueX = guardaSegueY = 0;
                faseSegue = SEGUE_LIVRE;
                botaoSegue = null;
                return;
            }
            float fatia = Math.min(1f, dp(140) / n);
            float mx = guardaSegueX * fatia, my = guardaSegueY * fatia;
            guardaSegueX -= mx;
            guardaSegueY -= my;
            aplicarSegue(b, mx, my);   // se bater na borda de novo, já inicia outra troca
            if (faseSegue == SEGUE_VOLTAR && Math.hypot(guardaSegueX, guardaSegueY) >= 0.4f) {
                handler.postDelayed(etapaSegue, 8);
            } else if (faseSegue == SEGUE_VOLTAR) {
                guardaSegueX = guardaSegueY = 0;
                faseSegue = SEGUE_LIVRE;
                botaoSegue = null;
            }
        }
    }

    // Soltou o tiro: a vista já volta para a tela, pronta, sem esperar o próximo
    // movimento do mouse (senão o primeiro movimento depois do tiro atrasa/corta).
    private void restaurarVista() {
        handler.postDelayed(() -> {
            if (!mira || overlay == null || !mapa.vistaLigada) return;
            if (dedoVista != 0 || faseVista != LIVRE || faseSegue != SEGUE_LIVRE) return;
            for (Mapa.Botao b : preso.keySet()) {
                if (b.segueMira || b.tipo.equals("habilidade")) return;
            }
            Point t = tela();
            dedoVista = descer(mapa.vistaX * t.x, mapa.vistaY * t.y, 0);
            vistaDesde = SystemClock.uptimeMillis();
            vistaDistancia = 0;
            quadro();
        }, QUADRO_JOGO);
    }

    // Área retangular em volta do ponto fixo da vista (como a área de olhar do
    // GG Mouse/Panda): grande para trocar pouco, mas sem cruzar a tela inteira.
    private float[] areaVista(Point t) {
        float margem = dp(14);
        float cx = mapa.vistaX * t.x, cy = mapa.vistaY * t.y;
        float meiaL = t.x * VISTA_MEIA_LARGURA, meiaA = t.y * VISTA_MEIA_ALTURA;
        return new float[]{
                Math.max(margem, cx - meiaL), Math.max(margem, cy - meiaA),
                Math.min(t.x - margem, cx + meiaL), Math.min(t.y - margem, cy + meiaA)};
    }

    private void aplicarVista(float mx, float my) {
        Point t = tela();
        Dedo d = dedos.get(dedoVista);
        if (d == null) {
            guardaX += mx;
            guardaY += my;
            faseVista = DESCER;
            etapaVista();
            return;
        }
        float[] a = areaVista(t);
        // anti-congelamento: arrastando há muito tempo/distância sem levantar, troca
        // agora (o movimento vai guardado e entra em fatias depois da troca)
        vistaDistancia += (float) Math.hypot(mx, my);
        long agora = SystemClock.uptimeMillis();
        if (vistaDesde == 0) vistaDesde = agora;
        if (agora - vistaDesde > VISTA_AUTO_RELEASE_MS
                || vistaDistancia > (a[2] - a[0]) * 6f) {
            guardaX += mx;
            guardaY += my;
            faseVista = DESCER;
            etapaVista();
            return;
        }
        float cabe = 1f;   // quanto deste movimento cabe antes da borda da área
        if (mx > 0) cabe = Math.min(cabe, (a[2] - d.x) / mx);
        if (mx < 0) cabe = Math.min(cabe, (a[0] - d.x) / mx);
        if (my > 0) cabe = Math.min(cabe, (a[3] - d.y) / my);
        if (my < 0) cabe = Math.min(cabe, (a[1] - d.y) / my);
        cabe = Math.max(0f, cabe);
        d.x += mx * cabe;
        d.y += my * cabe;
        quadro();
        if (cabe < 1f) {
            guardaX += mx * (1f - cabe);
            guardaY += my * (1f - cabe);
            faseVista = DESCER;
            etapaVista();   // handoff já: o dedo novo desce antes de o velho levantar
        }
    }

    private void etapaVista() {
        handler.removeCallbacks(etapa);
        if (!mira || overlay == null || mapa == null) {
            limparVista();
            return;
        }
        Point t = tela();
        if (faseVista == DESCER) {
            // HANDOFF: o dedo novo desce do lado oposto ao movimento ENQUANTO o
            // velho ainda está na tela; só depois o velho levanta. Nunca fica
            // zero dedo de vista na tela, que é quando o jogo cancela/congela
            // e o giro para no meio do 360°.
            float[] a = areaVista(t);
            float cx = limitar(mapa.vistaX * t.x, a[0], a[2]);
            float cy = limitar(mapa.vistaY * t.y, a[1], a[3]);
            float n = (float) Math.hypot(guardaX, guardaY);
            float px = cx, py = cy;
            if (n > 1f) {
                px = cx - guardaX / n * (a[2] - a[0]) / 2f * VISTA_RETORNO;
                py = cy - guardaY / n * (a[3] - a[1]) / 2f * VISTA_RETORNO;
                px = limitar(px, a[0] + dp(8), a[2] - dp(8));
                py = limitar(py, a[1] + dp(8), a[3] - dp(8));
            }
            dedoVistaAntigo = dedoVista;
            Dedo velho = dedos.get(dedoVistaAntigo);
            if (velho != null) ultimoSlotVista = velho.slot;
            dedoVista = descer(px, py, 0);
            vistaDesde = SystemClock.uptimeMillis();
            vistaDistancia = 0;
            Dedo novo = dedos.get(dedoVista);
            if (novo != null) novo.evitarSlot = ultimoSlotVista;
            quadro();
            if (dedoVistaAntigo != 0 && dedos.containsKey(dedoVistaAntigo)) {
                faseVista = LEVANTAR;
                handler.postDelayed(etapa, QUADRO_JOGO);
            } else {
                dedoVistaAntigo = 0;
                faseVista = VOLTAR;
                handler.postDelayed(etapa, QUADRO_JOGO);
            }
        } else if (faseVista == LEVANTAR) {
            soltar(dedoVistaAntigo);
            dedoVistaAntigo = 0;
            quadro();
            faseVista = VOLTAR;
            handler.postDelayed(etapa, 8);
        } else if (faseVista == VOLTAR) {
            // O movimento guardado durante a troca entra em fatias, nunca de uma vez:
            // despejar tudo num quadro só é o "acelera do nada" que o jogo ainda por
            // cima corta/suaviza. Fatias de até ~140dp a cada 8ms mantêm a velocidade.
            float n = (float) Math.hypot(guardaX, guardaY);
            if (n < 0.4f) {
                guardaX = guardaY = 0;
                faseVista = LIVRE;
                return;
            }
            float fatia = Math.min(1f, dp(140) / n);
            float mx = guardaX * fatia, my = guardaY * fatia;
            guardaX -= mx;
            guardaY -= my;
            boolean sobrou = Math.hypot(guardaX, guardaY) >= 0.4f;
            faseVista = LIVRE;   // aplicarVista pode disparar outra troca e somar o resto
            aplicarVista(mx, my);
            if (sobrou && faseVista == LIVRE) {
                faseVista = VOLTAR;
                handler.postDelayed(etapa, 8);
            }
        }
    }

    // mouse parado: o dedo volta ao começo sem mexer a câmera
    private void recentrarVista() {
        Dedo d = dedos.get(dedoVista);
        if (d == null || overlay == null || !mira || faseVista != LIVRE) return;
        Point t = tela();
        float[] a = areaVista(t);
        // só recentra se estiver longe do ponto fixo (perto da borda da área);
        // recentrar à toa é troca à toa, e toda troca é um risco de corte
        boolean longeX = Math.abs(d.x - mapa.vistaX * t.x) > (a[2] - a[0]) / 2f * 0.55f;
        boolean longeY = Math.abs(d.y - mapa.vistaY * t.y) > (a[3] - a[1]) / 2f * 0.55f;
        if (!longeX && !longeY) return;
        // desativado: troca só na borda da área (edge-release)
    }

    private void limparVista() {
        handler.removeCallbacks(etapa);
        handler.removeCallbacks(descansar);
        faseVista = LIVRE;
        guardaX = guardaY = 0;
        restoVistaX = restoVistaY = 0;
        handler.removeCallbacks(etapaSegue);
        faseSegue = SEGUE_LIVRE;
        guardaSegueX = guardaSegueY = 0;
        botaoSegue = null;
        handler.removeCallbacks(drenarMov);
        filaMovX = filaMovY = 0;
        drenandoMov = false;
        vistaDesde = 0;
        vistaDistancia = 0;
        if (dedoVistaAntigo != 0) soltar(dedoVistaAntigo);
        if (dedoSegueAntigo != 0) soltar(dedoSegueAntigo);
        dedoVistaAntigo = 0;
        dedoSegueAntigo = 0;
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

    // ---------- toques ----------
    private float limitar(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private int descer(float x, float y, long duracao) {
        Dedo d = new Dedo();
        d.inicio = SystemClock.uptimeMillis();
        d.x = x;
        d.y = y;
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
                // primeiro tenta um slot diferente do dedo que acabou de levantar:
                // reusar o mesmo na troca pode fazer o jogo ler "teleporte" em vez de levantar+descer
                for (int volta = 0; volta < 2 && d.slot < 0; volta++) {
                    for (int i = 0; i < slotUsado.length && d.slot < 0; i++) {
                        if (!slotUsado[i] && (volta == 1 || i != d.evitarSlot)) {
                            slotUsado[i] = true;
                            d.slot = i;
                        }
                    }
                }
                if (d.slot < 0) continue;
            }
            if (d.fim > 0) proximo = Math.min(proximo, d.fim);
            corpo.append(' ').append(d.slot).append(' ').append(d.x + origemX).append(' ').append(d.y + origemY);
            n++;
        }
        // o número só é liberado depois do quadro, para o dedo novo não repetir o do que saiu
        for (int s : liberar) slotUsado[s] = false;
        String q = "F " + n + corpo;
        // assinatura = quais slots estão na tela; mudou = dedo desceu/levantou = quadro obrigatório
        StringBuilder assinatura = new StringBuilder();
        for (Dedo d : dedos.values()) if (!d.solto && d.slot >= 0) assinatura.append(d.slot).append(',');
        boolean obrigatorio = !assinatura.toString().equals(ultimaAssinatura);
        if (!q.equals(ultimoQuadro) && escrever(q + "\n", obrigatorio)) {
            ultimoQuadro = q;
            ultimaAssinatura = assinatura.toString();
        }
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

    private boolean escrever(final String s, boolean obrigatorio) {
        final BufferedWriter w = escritor;
        if (w == null) {
            if (overlay != null && motorTurbo()) prepararInjetor();
            return false;
        }
        synchronized (saida) {
            String[] ultimo = saida.peekLast();
            if (!obrigatorio && ultimo != null && ultimo[1].equals("0")) {
                ultimo[0] = s;   // movimento velho ainda não enviado: vale só o mais novo
            } else {
                saida.addLast(new String[]{s, obrigatorio ? "1" : "0"});
            }
            if (drenando) return true;
            drenando = true;
        }
        fila.execute(() -> {
            while (true) {
                String texto;
                synchronized (saida) {
                    String[] item = saida.pollFirst();
                    if (item == null || escritor != w) {
                        drenando = false;
                        return;
                    }
                    texto = item[0];
                }
                try {
                    w.write(texto);
                    w.flush();
                } catch (IOException erro) {
                    // caiu: o próximo toque abre de novo
                    synchronized (saida) {
                        saida.clear();
                        drenando = false;
                    }
                    escritor = null;
                    handler.post(() -> {
                        ultimoQuadro = "F 0";
                        ultimaAssinatura = "";
                    });
                    return;
                }
            }
        });
        return true;
    }

    private void desligarInjetor() {
        final BufferedWriter w = escritor;
        final Process p = shell;
        escritor = null;
        shell = null;
        synchronized (saida) {
            saida.clear();
        }
        ultimoQuadro = "F 0";
        ultimaAssinatura = "";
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
