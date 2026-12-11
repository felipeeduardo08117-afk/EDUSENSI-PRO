package com.meuapp.ajustes;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Mouse Pro: mapeador de teclas para toque na tela (sem root).
// Cada tecla guarda em prefs "config", na chave "map_<codigo>", o texto:
//   modo|x|y|atrasoMs|duracaoMs|delayMs|repetir(0/1)|intervaloMs
// modo: "tap" (toque ao apertar), "hold" (segura enquanto a tecla estiver apertada),
//       "macro" (toque ao apertar; com repetir=1 repete a cada intervaloMs enquanto segura)
// Teclas sem mapeamento passam normalmente para o jogo.
//
// Todos os dedos ativos (teclas seguradas, toques, joystick) vão no MESMO gesto a cada passo,
// por isso várias teclas funcionam ao mesmo tempo.
public class MapeadorService extends AccessibilityService {

    static final String PREFIXO = "map_";

    // Instância ativa do serviço (null quando o acesso está desligado)
    static MapeadorService ativo;

    // Onde a janela do HUD começa na tela: as bolinhas são desenhadas nessa origem,
    // então os toques somam esse deslocamento para cair exatamente em cima do desenho
    static float origemX = 0, origemY = 0;

    private static final int DUR = 30;                 // pedaço do traço quando há dedo se mexendo ou toque curto (ms)
    private static final int PEDACO_PARADO = 100;      // pedaço quando só há tecla segurada parada (menos cortes)
    private static final int ID_TOQUE_INICIO = 1000000;

    // Botões do mouse ganham códigos próprios (não são teclas do Android), para caber no HUD e no gabarito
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
    private String pacoteAberto;   // jogo com o mapeador aberto (fecha junto com ele)
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<Integer, Long> ultimoDisparo = new HashMap<>();
    private final HashMap<Integer, Runnable> agendados = new HashMap<>();
    private final boolean[] joyTeclas = new boolean[4];          // W, A, S, D
    private final LinkedHashMap<Integer, Dedo> dedos = new LinkedHashMap<>();
    private int proximoIdToque = ID_TOQUE_INICIO;
    private boolean tickAgendado = false;
    private final Runnable tick = this::pulsar;

    // Um dedo na tela: começa em (px,py), vai até (x,y). Solto = último pedaço.
    static class Dedo {
        float x, y, px, py;
        long duracao = 1000;                            // só usado no primeiro pedaço de toque curto
        GestureDescription.StrokeDescription ultimo;
        boolean solto;
        long restanteMs;    // toque curto: tempo que ainda falta em ms (0 = sem limite, tecla segurada)
        boolean esperando;  // joystick: primeiro pedaço parado no centro
        boolean iniciado;   // tecla segurada: o dedo já foi apertado (fica apertado até soltar)
        float alvoX, alvoY;

        // último ponto que o sistema confirmou (onde o jogo sabe que o dedo está)
        float cfx, cfy;
        // ponto do último traço enviado (confirmado só quando o gesto termina)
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
        boolean aoSoltar;   // toque só quando a tecla é solta (não vale para Segurar)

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
        // Tecla que suspende o Vista (escolhida em Ajustes)
        if (e.getKeyCode() == prefs.getInt("suspender_tecla", -1)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) alternarSuspensao();
            return true;
        }
        // Tecla que esconde e mostra o HUD (escolhida em Ajustes)
        if (overlay != null && e.getKeyCode() == prefs.getInt("tecla_esconder", -1)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                overlay.alternarVisibilidade();
            }
            return true;
        }
        if (joyTratar(e)) return true;

        int tecla = e.getKeyCode();
        Config c = Config.ler(prefs.getString(PREFIXO + tecla, null));
        if (c == null) return false; // não mapeada: o jogo recebe normalmente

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
        if (c.aoSoltar && !c.modo.equals("hold")) return; // este toque só sai ao soltar a tecla
        long agora = SystemClock.uptimeMillis();
        Long ultimo = ultimoDisparo.get(tecla);
        if (ultimo != null && agora - ultimo < c.depois) return; // delay entre apertos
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

    // Tecla segurada: um dedo que só sai quando a tecla é solta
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

    // Macro com repetição: toca, e repete a cada intervalo enquanto a tecla estiver apertada
    private void repetir(final int tecla, final Config c) {
        toque(c.x, c.y, c.duracao);
        Runnable proximo = () -> repetir(tecla, c);
        agendados.put(tecla, proximo);
        handler.postDelayed(proximo, c.intervalo);
    }

    // Toque curto: um dedo que entra e sai
    private void toque(float x, float y, long duracao) {
        Dedo d = new Dedo(x, y);
        d.restanteMs = Math.max(1, duracao);
        dedos.put(proximoIdToque++, d);
        agendarTick();
    }

    // ---------- Joystick (W A S D) ----------

    private boolean joyTratar(KeyEvent e) {
        // Teclas de andar podem ser trocadas em Joystick > Teclas de andar (padrão W A S D)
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

    // Dedo do joystick: sai do centro e vai até a borda na direção das teclas; volta ao centro ao soltar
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
        // Margem de segurança: o dedo nunca vai até a borda da tela (onde o Android pega o toque e cancela)
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float margem = 48 * dm.density;
        tx = Math.max(margem, Math.min(dm.widthPixels - margem, tx));
        ty = Math.max(margem, Math.min(dm.heightPixels - margem, ty));
        if (d == null) {
            d = new Dedo(cx, cy);
            d.esperando = true; // o primeiro pedaço fica parado no centro, para o jogo registrar o centro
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

    // ---------- Envio dos gestos ----------
    // Cada pedaço leva TODOS os dedos (mesmo tamanho), para o multi-toque ficar sincronizado.
    // Modo contínuo (padrão): o próximo pedaço sai no tempo certo, sem esperar o anterior terminar
    // (até MAX_VOO gestos em voo). Assim o dedo não é solto entre um pedaço e outro.
    // Modo atual: só envia o próximo quando o anterior termina.
    private static final int MAX_VOO = 2;
    private int emVoo = 0;          // gestos enviados e ainda não terminados
    private int epoca = 0;          // muda quando o sistema cancela um gesto (ignora callbacks antigos)
    private int cancelamentos = 0;  // muitos cancelamentos seguidos: volta ao modo atual

    private boolean motorContinuo() {
        return cancelamentos < 3 && prefs.getInt("motor_continuo", 1) == 1;
    }

    // Só um gesto em voo por vez. Com dois, um toque novo (outra tecla) cancelava o gesto do analógico.
    private int maxVoo() {
        return 1;
    }

    // Pede um pedaço já (ex.: toque novo, tecla solta)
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

    // Tick: envia o próximo pedaço quando há espaço no pipeline
    private void pulsar() {
        tickAgendado = false;
        if (dedos.isEmpty()) return;
        if (emVoo >= maxVoo()) {
            adiarTick(5);
            return;
        }
        boolean precisa = enviarPasso();
        if (precisa && motorContinuo() && !dedos.isEmpty()) adiarTick(DUR);
    }

    // Monta e envia um gesto com os dedos que precisam de traço agora.
    // Tecla segurada parada NÃO recebe pedaços: o dedo fica apertado (um toque que começa e
    // só é soltado quando a tecla é solta), como um dedo de verdade. Toque curto e movimento usam DUR.
    // Devolve true se ainda há algo a enviar (toque em andamento ou dedo com movimento pendente).
    private boolean enviarPasso() {
        if (dedos.isEmpty()) return false;

        GestureDescription.Builder b = new GestureDescription.Builder();
        List<Integer> fim = new ArrayList<>();
        final HashMap<Integer, float[]> ate = new HashMap<>();   // ponto final de cada dedo neste gesto
        boolean algum = false;
        for (Map.Entry<Integer, Dedo> e : dedos.entrySet()) {
            Dedo d = e.getValue();
            boolean toque = d.restanteMs > 0;

            // 1) primeiro contato de uma tecla segurada: aperta (sem soltar)
            if (!toque && !d.iniciado) {
                if (d.solto) {          // soltou antes de chegar a apertar: nada a enviar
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

            // 2) dedo já apertado (ou toque curto): calcula onde ele deve estar agora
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
            // tecla segurada parada e ainda apertada: não precisa de nada agora
            if (!toque && parado && !d.solto) {
                // tecla segurada parada: entra neste gesto como continuação. Sem isso, o gesto de outra tecla
                // (ex.: pular) faz o sistema cancelar o dedo do analógico.
                Path fica = new Path();
                fica.moveTo(d.px + origemX, d.py + origemY);
                GestureDescription.StrokeDescription continuacao = d.ultimo.continueStroke(fica, 0, 1, true);
                b.addStroke(continuacao);
                d.ultimo = continuacao;
                ate.put(e.getKey(), new float[]{d.px, d.py});
                algum = true;
                continue;
            }

            Path p = new Path();
            p.moveTo(d.px + origemX, d.py + origemY);
            if (parado) {
                // toque curto parado: deslocamento de 0,01 px (invisível). Soltar parado: toque sem movimento.
                if (toque) {
                    x += 0.01f;
                    p.lineTo(x + origemX, y + origemY);
                }
            } else {
                p.lineTo(x + origemX, y + origemY);
            }
            // pedaço de movimento ou toque: DUR; soltar parado: 1 ms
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
        boolean ok = dispatchGesture(b.build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gesto) {
                emVoo--;
                if (ep == epoca) confirmar(ate);
                terminou();
            }

            @Override
            public void onCancelled(GestureDescription gesto) {
                // o sistema cancelou: cada dedo recomeça do último ponto que o jogo recebeu
                emVoo--;
                if (ep == epoca) falhou();
                terminou();
            }
        }, handler);
        if (!ok) {
            // o sistema recusou o gesto: recomeça os dedos do último ponto confirmado
            emVoo--;
            if (ep == epoca) falhou();
        }
        return temPendencia();
    }

    // Ainda há toque em andamento ou dedo com movimento pendente?
    private boolean temPendencia() {
        for (Dedo d : dedos.values()) {
            if (d.restanteMs > 0 || d.x != d.px || d.y != d.py || d.esperando) return true;
        }
        return false;
    }

    // Gesto terminou: os pontos enviados nele viraram os pontos confirmados de cada dedo
    private void confirmar(HashMap<Integer, float[]> ate) {
        for (Map.Entry<Integer, float[]> e : ate.entrySet()) {
            Dedo d = dedos.get(e.getKey());
            if (d != null) {
                d.cfx = e.getValue()[0];
                d.cfy = e.getValue()[1];
            }
        }
    }

    // Gesto cancelado: os traços não valeram, e cada dedo volta ao último ponto confirmado
    private void falhou() {
        epoca++;
        cancelamentos++;
        recomecar();
    }

    private void recomecar() {
        for (Dedo d : dedos.values()) {
            d.ultimo = null;
            d.iniciado = false;   // o dedo levantou: uma tecla segurada aperta de novo do último ponto
            d.px = d.cfx;
            d.py = d.cfy;
        }
    }

    private void terminou() {
        // no modo atual, o próximo pedaço sai quando este termina; no contínuo, o tick já cuida disso
        if (!motorContinuo() && !dedos.isEmpty()) agendarTick();
    }

    // ---------- Overlay e ciclo de vida ----------

    // Abre a janela flutuante sobre o jogo
    public void abrirOverlay(String pacote) {
        pacoteAberto = pacote;
        handler.post(() -> {
            fecharOverlay();
            overlay = new MapeadorOverlay(this, pacote);
            overlay.mostrar();
        });
    }

    public void fecharOverlay() {
        soltarVista();          // não deixa o dedo da vista preso na tela
        modoCamera = false;
        if (overlay != null) {
            overlay.remover();
            overlay = null;
        }
    }

    // ---------- Vista: o mouse gira a câmera a partir do ponto da vista ----------
    private static final int ID_VISTA_BASE = 3000000;
    private int idVista = ID_VISTA_BASE;
    private boolean vistaEmCurso = false;
    private boolean modoCamera = false;   // suspenso: seta presa no Vista e o mouse gira a câmera
    private float vistaOx, vistaOy, vistaX, vistaY;

    private void iniciarVista(String v) {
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
        idVista++;
        Dedo d = new Dedo(vistaOx, vistaOy);
        d.esperando = true;   // primeiro pedaço parado no ponto da vista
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

    // Chamado pelo leitor do mouse (na thread principal) com o deslocamento em contagens do mouse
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
        // raio maior: o dedo da vista troca de ponto com menos frequência (cada troca levanta e recoloca o dedo)
        float raio = 110 * getResources().getDisplayMetrics().density;
        if (Math.hypot(nx - vistaOx, ny - vistaOy) > raio) {
            // chegou na borda: levanta o dedo e recoloca no ponto da vista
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

    // Suspender liga o modo câmera (seta presa no Vista); de novo, volta ao cursor livre
    void alternarSuspensao() {
        modoCamera = !modoCamera;
        if (!modoCamera) soltarVista();
        if (overlay != null) overlay.modoCamera(modoCamera);
    }

    // Botão do mouse (chamado na thread principal): suspender tem prioridade; senão, age como uma tecla mapeada
    void mouseBotao(String nome, boolean baixo) {
        if (nome.isEmpty()) return;
        if (nome.equals(prefs.getString("suspender_mouse", ""))) {
            if (baixo) alternarSuspensao();
            return;
        }
        int codigo = codigoDoBotao(nome);
        if (codigo < 0) return;
        Config c = Config.ler(prefs.getString(PREFIXO + codigo, null));
        if (c == null) return; // botão não mapeado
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
        // Quando o jogo fecha (outra tela vai para o primeiro plano), o mapeador fecha junto.
        // Vale para qualquer jogo: compara o pacote da janela com o do jogo aberto.
        if (overlay == null || evento.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence janela = evento.getPackageName();
        if (janela == null) return;
        String pkg = janela.toString();
        if (pkg.equals(pacoteAberto) || pkg.equals(getPackageName())) return;
        // teclado e barra do sistema não fecham o mapeador
        if (pkg.contains("systemui") || pkg.contains("inputmethod") || pkg.contains("keyboard")) return;
        fecharOverlay();
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacksAndMessages(null);
        agendados.clear();
        dedos.clear();
        emVoo = 0;
        epoca++;
        tickAgendado = false;
        for (int i = 0; i < joyTeclas.length; i++) joyTeclas[i] = false;
    }
}
