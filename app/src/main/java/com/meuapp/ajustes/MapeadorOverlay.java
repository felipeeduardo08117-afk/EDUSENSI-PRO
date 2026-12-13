package com.meuapp.ajustes;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Mouse Pro: central flutuante sobre o jogo.
// - Botão E arrastável abre a central.
// - Editar HUD: liga o modo de edição (bolinhas arrastáveis) até apertar Salvar.
// - Toque 2 vezes numa bolinha abre as opções dela.
// - Valores com uma casa decimal; os botões + e - aceleram quando você segura.
// - Prefs: teclas em "map_<codigo>", joystick em "joy", vista em "vista"; ajustes globais em "config".
public class MapeadorOverlay {

    private static final int BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;

    static final int NENHUM = -999;
    static final int JOY = -1;
    static final int VISTA = -2;
    private static final int LARGURA_CARTAO = 460;

    // Teclas que aparecem na lista para adicionar
    private static final List<Integer> TECLAS = new ArrayList<>();

    static {
        for (int c = KeyEvent.KEYCODE_A; c <= KeyEvent.KEYCODE_Z; c++) TECLAS.add(c);
        for (int c = KeyEvent.KEYCODE_0; c <= KeyEvent.KEYCODE_9; c++) TECLAS.add(c);
        for (int c = KeyEvent.KEYCODE_F1; c <= KeyEvent.KEYCODE_F12; c++) TECLAS.add(c);
        int[] extra = {KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_CTRL_LEFT,
                KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_GRAVE};
        for (int c : extra) TECLAS.add(c);
        for (int c = MapeadorService.MOUSE_1; c <= MapeadorService.MOUSE_5; c++) TECLAS.add(c);
    }

    // Valor editável. Para casas = 1, o valor guardado é em décimos (15 = 1,5).
    interface Num {
        int ler();

        void gravar(int v);
    }

    // Ação dos botões + e -; "mult" acelera quando o botão é segurado
    private interface Acao {
        void rodar(int mult);
    }

    private final MapeadorService servico;
    private final String pacote;
    private final WindowManager janelas;
    private final SharedPreferences prefs;
    private final Handler tela = new Handler(Looper.getMainLooper());
    private final float densidade;
    private final int telaLarg, telaAlt;

    private FrameLayout camada;
    private WindowManager.LayoutParams camadaPar, menuPar;
    private int xFechado, yFechado;   // posição do botão E enquanto a central está fechada
    private LinearLayout menuRaiz, cartao, botaoE;
    private final List<LinearLayout> todasPaginas = new ArrayList<>();
    private LinearLayout paginaPrincipal, paginaHud, paginaTeclas, paginaConfig, paginaJoy,
            paginaVista, paginaPerfil, paginaAjustes;
    private LinearLayout conteudoTeclas, conteudoConfig, conteudoJoy, conteudoVista;
    private final LinearLayout[] perfilTiles = new LinearLayout[3];
    private TextView txtFps;

    private boolean editando = false;
    private boolean mostrando = false;
    boolean aguardandoTecla = false;
    private int perfilAtivo = 1;
    private static final String CODIGO_HUD = "ED1:";     // prefixo do código copiado/compartilhado
    private boolean ocultos = false;                      // HUD escondido pela tecla
    private boolean capturandoEsconder = false;
    private int perfilDestino = 1;
    private EditText campoColar;
    private LinearLayout caixaColar;
    private LinearLayout esconderTile;
    private MouseSeta seta;
    private Bitmap skin;                 // seta PNG importada (null = seta padrão)
    private LinearLayout linhaCorSeta;
    private WindowManager.LayoutParams setaPar;
    private float setaX, setaY;
    private Thread leitorMouse;
    private Process processoMouse;
    private volatile boolean lendoMouse = false;
    private LinearLayout setaTile;
    private CapturaView captura;                // janela que captura o mouse enquanto o ponteiro virtual está ligado
    private WindowManager.LayoutParams capturaPar;
    private boolean capturando = false;         // o mouse real está capturado agora
    private boolean querCaptura = false;        // o ponteiro virtual está ligado: a captura deve ficar ativa
    private volatile boolean capturandoSuspensao = false;   // próxima tecla/botão vira a tecla de suspender
    private LinearLayout suspenderTile, setaModoTile;
    private boolean modoCamera = false;   // espelha o modo do serviço: seta presa no Vista
    private String capturandoJoy = null;                  // tecla de andar (joy_w/a/s/d) aguardando a próxima tecla
    private int teclaSel = NENHUM;      // bolinha de tecla aberta nas opções
    private int trocandoDe = NENHUM;    // tecla que está sendo trocada por outra
    private String alvoCaptura = null;  // preferência (ex.: "vista_seta") que recebe a próxima tecla
    private int ultimoId = NENHUM;      // controle de toque duplo
    private long ultimoTempo = 0;

    MapeadorOverlay(MapeadorService servico, String pacote) {
        this.servico = servico;
        this.pacote = pacote;
        this.janelas = (WindowManager) servico.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = servico.getSharedPreferences("config", Context.MODE_PRIVATE);
        DisplayMetrics dm = servico.getResources().getDisplayMetrics();
        this.densidade = dm.density;
        this.telaLarg = dm.widthPixels;
        this.telaAlt = dm.heightPixels;
    }

    // Lê um sim/não mesmo se o valor foi salvo como texto (perfis antigos)
    private boolean lerBool(String chave, boolean padrao) {
        Object v = prefs.getAll().get(chave);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return "true".equals(v);
        return padrao;
    }

    private int dp(int v) {
        return (int) (v * densidade);
    }

    // ---------- Abrir e fechar ----------

    void mostrar() {
        if (mostrando) return;
        mostrando = true;
        perfilAtivo = prefs.getInt("perfil_ativo_" + pacote, 1);
        aplicarPerfil(perfilAtivo);

        camada = new FrameLayout(servico);
        camadaPar = parametros(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        camadaPar.gravity = Gravity.TOP | Gravity.START;
        janelas.addView(camada, camadaPar);
        redesenharBolhas();
        // mede onde a janela começa na tela (para o toque cair no mesmo lugar do desenho)
        camada.post(() -> {
            int[] onde = new int[2];
            camada.getLocationOnScreen(onde);
            MapeadorService.origemX = onde[0];
            MapeadorService.origemY = onde[1];
        });

        // Seta virtual: janela de tela inteira, transparente, que NÃO recebe toque (o toque passa por ela)
        seta = new MouseSeta(servico);
        setaPar = parametros(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        setaPar.gravity = Gravity.TOP | Gravity.START;
        android.util.DisplayMetrics dmSeta = servico.getResources().getDisplayMetrics();
        setaX = dmSeta.widthPixels / 2f;          // começa no centro, como o GG
        setaY = dmSeta.heightPixels / 2f;
        recarregarSeta();

        menuRaiz = new LinearLayout(servico);
        menuRaiz.setOrientation(LinearLayout.VERTICAL);
        botaoE = criarBotaoE();
        cartao = criarCartao();
        cartao.setVisibility(View.GONE);
        menuRaiz.addView(botaoE);
        menuRaiz.addView(cartao);
        // ao entrar no jogo o ícone do menu fica escondido; a tecla F1 mostra
        menuRaiz.setVisibility(View.GONE);

        menuPar = parametros(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, BASE);
        menuPar.gravity = Gravity.TOP | Gravity.START;
        menuPar.x = dp(12);
        menuPar.y = dp(140);
        janelas.addView(menuRaiz, menuPar);
        aplicarVisual();

        modoCamera = false;
        // Captura do mouse: esconde a seta real e entrega só o movimento para a seta virtual
        captura = new CapturaView(servico);
        capturaPar = parametros(1, 1, BASE & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        capturaPar.gravity = Gravity.TOP | Gravity.START;
        janelas.addView(captura, capturaPar);
        captura.setOnCapturedPointerListener((v, ev) -> {
            capturarMouse(ev);
            return true;
        });

        // A seta fica por cima de tudo (menu incluso), mas não recebe toque
        janelas.addView(seta, setaPar);
        atualizarCaptura();
        iniciarMouse();
    }

    // Janela de captura: pointer capture só funciona quando a janela tem foco.
    // Então pede a captura assim que o sistema der o foco a ela.
    private class CapturaView extends View {
        CapturaView(Context c) {
            super(c);
        }

        @Override
        public void onWindowFocusChanged(boolean temFoco) {
            super.onWindowFocusChanged(temFoco);
            if (temFoco) pedirCaptura();
        }
    }

    private void pedirCaptura() {
        if (captura == null || !querCaptura || capturando) return;
        try {
            captura.requestFocus();
            captura.requestPointerCapture();
            capturando = true;
        } catch (IllegalStateException erro) {
            // ainda sem foco de janela; tenta de novo quando o foco chegar
        }
    }

    void remover() {
        if (!mostrando) return;
        mostrando = false;
        pararMouse();
        try {
            if (captura != null) {
                if (capturando) captura.releasePointerCapture();
                janelas.removeView(captura);
            }
            captura = null;
            capturando = false;
            if (seta != null) janelas.removeView(seta);
            seta = null;
            if (camada != null) janelas.removeView(camada);
            if (menuRaiz != null) janelas.removeView(menuRaiz);
        } catch (IllegalArgumentException jaRemovida) {
            // a janela já foi removida pelo sistema
        }
    }

    private WindowManager.LayoutParams parametros(int w, int h, int flags) {
        return new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
    }

    private void atualizarMenu() {
        janelas.updateViewLayout(menuRaiz, menuPar);
    }

    // Esconde ou mostra o HUD inteiro (tecla escolhida em Ajustes)
    void alternarVisibilidade() {
        if (camada == null || menuRaiz == null) return;
        ocultos = !ocultos;
        int v = ocultos ? View.INVISIBLE : View.VISIBLE;
        camada.setVisibility(v);   // o botão E e o menu continuam, para você poder usar o mouse real
        atualizarCaptura();
    }

    private boolean cartaoAberto() {
        return cartao != null && cartao.getVisibility() == View.VISIBLE;
    }

    // Modo jogo (HUD mostrado, menu fechado, seta virtual ligada): captura o mouse e esconde a seta real.
    // Fora disso (HUD escondido ou menu aberto): o mouse real volta ao normal.
    private void atualizarCaptura() {
        if (captura == null || capturaPar == null || seta == null || setaPar == null) return;
        boolean virtual = !ocultos && setaVisivel();   // ponteiro virtual ligado (vale também com o menu aberto)
        try {
            if (virtual && !querCaptura) {
                querCaptura = true;
                capturaPar.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                janelas.updateViewLayout(captura, capturaPar);
                captura.post(this::pedirCaptura);   // se a janela já tinha foco, pede agora
            } else if (!virtual && querCaptura) {
                querCaptura = false;
                if (capturando) captura.releasePointerCapture();
                capturando = false;
                capturaPar.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                janelas.updateViewLayout(captura, capturaPar);
            }
            seta.setVisibility(virtual && !modoCamera ? View.VISIBLE : View.GONE);
        } catch (IllegalArgumentException | IllegalStateException erro) {
            // janela ainda não pronta ou já removida
        }
    }

    // Eventos do mouse capturado: movimento vira a seta virtual (e a vista); botões viram toque ou tecla
    private void capturarMouse(android.view.MotionEvent ev) {
        int acao = ev.getActionMasked();
        if (acao == android.view.MotionEvent.ACTION_BUTTON_PRESS
                || acao == android.view.MotionEvent.ACTION_BUTTON_RELEASE) {
            String nome = nomeBotaoAndroid(ev.getActionButton());
            if (!nome.isEmpty()) botaoMouseRecebido(nome, acao == android.view.MotionEvent.ACTION_BUTTON_PRESS);
            return;
        }
        if (acao == android.view.MotionEvent.ACTION_SCROLL) {
            if (ev.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL) != 0) botaoMouseRecebido("REL_WHEEL", true);
            return;
        }
        // movimento com decimais: nada se perde nos movimentos lentos
        float dx = ev.getAxisValue(android.view.MotionEvent.AXIS_RELATIVE_X);
        float dy = ev.getAxisValue(android.view.MotionEvent.AXIS_RELATIVE_Y);
        if (dx != 0 || dy != 0) {
            moverSeta(dx, dy);
            if (servico != null) servico.mouseMovido(dx, dy);
        }
    }

    private static String nomeBotaoAndroid(int b) {
        switch (b) {
            case android.view.MotionEvent.BUTTON_PRIMARY: return "BTN_MOUSE";
            case android.view.MotionEvent.BUTTON_SECONDARY: return "BTN_RIGHT";
            case android.view.MotionEvent.BUTTON_TERTIARY: return "BTN_MIDDLE";
            case android.view.MotionEvent.BUTTON_BACK: return "BTN_SIDE";
            case android.view.MotionEvent.BUTTON_FORWARD: return "BTN_EXTRA";
            default: return "";
        }
    }

    // ---------- Seta do mouse ----------

    // Lê os movimentos do mouse com "getevent" (Shizuku) e move a seta na tela
    // TESTE: true = não inicia o leitor do mouse (a seta não se move, mas o clique do mouse fica livre)
    private static final boolean TESTE_SEM_LEITOR_MOUSE = true;   // o mouse agora vem pela captura

    private void iniciarMouse() {
        if (TESTE_SEM_LEITOR_MOUSE) return;
        if (leitorMouse != null) return;
        lendoMouse = true;
        leitorMouse = new Thread(() -> {
            try {
                processoMouse = MainActivity.abrirProcesso("getevent -l");
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(processoMouse.getInputStream()));
                int dx = 0, dy = 0;
                String linha;
                while (lendoMouse && (linha = r.readLine()) != null) {
                    if (linha.contains("EV_REL")) {
                        if (linha.contains("REL_X")) dx += valorHex(linha);
                        else if (linha.contains("REL_Y")) dy += valorHex(linha);
                        else if (linha.contains("REL_WHEEL") || linha.contains("REL_HWHEEL")) {
                            if (valorHex(linha) != 0) {
                                final String n = linha.contains("REL_HWHEEL") ? "REL_HWHEEL" : "REL_WHEEL";
                                tela.post(() -> botaoMouseRecebido(n, true));
                            }
                        }
                    } else if (linha.contains("EV_KEY") && linha.contains("BTN_")
                            && (linha.trim().endsWith("DOWN") || linha.trim().endsWith("UP"))) {
                        // só botões do mouse (teclas do teclado chegam pelo onKeyEvent do serviço)
                        final String n = nomeBotao(linha);
                        final boolean baixo = linha.trim().endsWith("DOWN");
                        if (!n.isEmpty()) tela.post(() -> botaoMouseRecebido(n, baixo));
                    } else if (linha.contains("SYN_REPORT") && (dx != 0 || dy != 0)) {
                        final int mx = dx, my = dy;
                        dx = 0;
                        dy = 0;
                        // só a vista usa o movimento; a seta é a real do Android (não é mais desenhada pelo app)
                        tela.post(() -> {
                            if (servico != null) servico.mouseMovido(mx, my);
                        });
                    }
                }
            } catch (Exception erro) {
                // sem Shizuku ou processo encerrado: a seta fica parada
            }
        }, "seta-mouse");
        leitorMouse.setDaemon(true);
        leitorMouse.start();
    }

    // Nome do botão numa linha do getevent, ex.: "/dev/input/event9: EV_KEY BTN_MOUSE DOWN" -> "BTN_MOUSE"
    private static String nomeBotao(String linha) {
        String[] p = linha.trim().split("\\s+");
        for (int i = 0; i < p.length - 1; i++) {
            if (p[i].equals("EV_KEY")) return p[i + 1];
        }
        return "";
    }

    // Botão/rolagem do mouse: ou está sendo escolhido para suspender, ou suspende o Vista
    private void botaoMouseRecebido(String nome, boolean baixo) {
        if (capturandoSuspensao) {
            if (!baixo) return;
            capturandoSuspensao = false;
            aguardandoTecla = false;
            prefs.edit().putString("suspender_mouse", nome).remove("suspender_tecla").apply();
            if (suspenderTile != null) ((TextView) suspenderTile.getChildAt(1)).setText(subSuspender());
            toast("Suspender Vista: " + nome + ".");
            voltarAposSuspensao();
            return;
        }
        // escolhendo uma tecla no gabarito/HUD: o botão do mouse vira a tecla (com nome, ex.: "Mouse L")
        if (aguardandoTecla && baixo) {
            int codigo = MapeadorService.codigoDoBotao(nome);
            if (codigo >= 0) {
                tecla(codigo);
                return;
            }
        }
        // botão escolhido para suspender a Vista: sempre passa para o serviço (vale com a seta visível e suspensa)
        if (nome.equals(prefs.getString("suspender_mouse", "")) && servico != null) {
            servico.mouseBotao(nome, baixo);
            return;
        }
        boolean setaNaTela = !ocultos && setaVisivel() && seta != null;
        // Seta visível (modo normal): o botão esquerdo é sempre um toque na seta, e os outros botões não fazem nada.
        // Assim o menu e o jogo recebem o clique da seta, sem disparar tecla do HUD.
        if (setaNaTela && !modoCamera) {
            if (MapeadorService.codigoDoBotao(nome) == MapeadorService.MOUSE_1 && servico != null) {
                servico.cliqueVirtualBotao(0, baixo,
                        setaX - MapeadorService.origemX, setaY - MapeadorService.origemY);
            }
            return;
        }
        // HUD escondido: o mouse é o normal, sem teclas do HUD
        if (ocultos) return;
        // Vista suspensa: as teclas do mouse do HUD funcionam
        if (servico != null) servico.mouseBotao(nome, baixo);
    }

    private String subSuspender() {
        String m = prefs.getString("suspender_mouse", "");
        if (!m.isEmpty()) return "Botão do mouse: " + m + " (toque para trocar)";
        int k = prefs.getInt("suspender_tecla", -1);
        return k < 0 ? "Selecionar tecla ou botão do mouse" : "Tecla: " + nomeTecla(k) + " (toque para trocar)";
    }

    // De onde veio o pedido da tecla de suspender: a página Vista ou Ajustes
    private boolean suspensaoPelaVista = false;

    // Depois de escolher a tecla de suspender: volta para a página de onde veio
    private void voltarAposSuspensao() {
        if (suspensaoPelaVista) {
            montarVista();
            reabrir(paginaVista);
        } else {
            reabrir(paginaAjustes);
        }
    }

    private void capturarSuspensao() {
        capturandoSuspensao = true;
        aguardandoTecla = true;
        alvoCaptura = null;
        trocandoDe = NENHUM;
        abrirCartao(false);
        toast("Aperte uma tecla ou um botão do mouse (ou a rolagem).");
    }

    private void pararMouse() {
        lendoMouse = false;
        if (processoMouse != null) {
            processoMouse.destroy();
            processoMouse = null;
        }
        leitorMouse = null;
        if (seta != null) seta.setVisibility(View.GONE);
    }

    private static int valorHex(String linha) {
        String[] p = linha.trim().split("\\s+");
        try {
            return (int) Long.parseLong(p[p.length - 1], 16);
        } catch (NumberFormatException erro) {
            return 0;
        }
    }

    // Chamado pelo serviço ao suspender: a seta vai para o Vista e fica presa lá
    // Suspenso (Vista): a seta some e o mouse gira a câmera; o ponto do Vista fica pressionado na tela.
    // Ao voltar, a seta reaparece no ponto do Vista.
    void modoCamera(boolean on) {
        modoCamera = on;
        if (on) {
            String v = prefs.getString("vista", null);
            if (v != null) {
                String[] p = v.split("\\|");
                if (p.length >= 2) {
                    try {
                        setaX = Float.parseFloat(p[0]);
                        setaY = Float.parseFloat(p[1]);
                    } catch (NumberFormatException erro) {
                        // mantém a posição atual
                    }
                }
            }
        }
        atualizarCaptura();   // a captura continua (o mouse ainda gira a câmera); só a seta some/aparece
    }

    // O ponteiro virtual aparece se estiver ligado (ícone de ponteiro em Ajustes) e o HUD não estiver escondido
    private boolean setaVisivel() {
        return lerBool("seta_mouse", true);
    }

    // Move a seta pelo movimento do mouse (decimal, sem atraso extra: só desenha de novo)
    private void moverSeta(float dx, float dy) {
        if (!capturando || seta == null || modoCamera) return;
        float k = prefs.getInt("seta_vel", 100) / 100f;   // velocidade ajustável em Ajustes
        float tam = tamanhoSetaPx();
        // tamanho real da tela na orientação atual (o celular pode estar deitado): o tamanho guardado no início não serve
        android.graphics.Point real = new android.graphics.Point();
        ((android.view.WindowManager) servico.getSystemService(Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealSize(real);
        setaX = Math.max(0, Math.min(real.x - tam, setaX + dx * k));
        setaY = Math.max(0, Math.min(real.y - tam, setaY + dy * k));
        seta.invalidate();
        // se o botão esquerdo está apertado, o toque acompanha a seta virtual
        if (servico != null) {
            servico.atualizarClique(setaX - MapeadorService.origemX, setaY - MapeadorService.origemY);
        }
    }

    private String textoSeta() {
        return lerBool("seta_mouse", true)
                ? "Ligado: a seta real some e a virtual segue o mouse" : "Desligado: usa a seta real";
    }

    private void alternarSeta() {
        boolean ligada = !lerBool("seta_mouse", true);
        prefs.edit().putBoolean("seta_mouse", ligada).apply();
        atualizarCaptura();
        if (setaTile != null) ((TextView) setaTile.getChildAt(1)).setText(textoSeta());
    }

    private int tamanhoSetaPx() {
        return dp(prefs.getInt("seta_tam", 26));
    }

    private int corSeta() {
        return prefs.getInt("seta_cor", 0xFFFF1A1A);
    }

    private void aplicarTamanhoSeta() {
        if (seta != null) seta.invalidate();
    }

    // Carrega a skin PNG importada (se houver) e redesenha a seta
    private void recarregarSeta() {
        skin = null;
        if (lerBool("seta_skin_ativa", false)) {
            skin = BitmapFactory.decodeFile(new File(servico.getFilesDir(), "seta_skin.png").getPath());
        }
        aplicarTamanhoSeta();
    }

    private void importarSeta() {
        Intent i = new Intent(servico, ImportarSetaActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        servico.startActivity(i);
        abrirCartao(false);   // fecha a central para mostrar o seletor de imagem
    }

    // Linha com bolinhas de cor (a escolhida fica com contorno vermelho)
    private LinearLayout novaLinhaCores() {
        linhaCorSeta = new LinearLayout(servico);
        linhaCorSeta.setOrientation(LinearLayout.HORIZONTAL);
        linhaCorSeta.setGravity(Gravity.CENTER_VERTICAL);
        linhaCorSeta.setPadding(dp(12), dp(8), dp(12), dp(8));
        linhaCorSeta.setBackground(fundoTile());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        linhaCorSeta.setLayoutParams(lp);
        montarLinhaCores();
        return linhaCorSeta;
    }

    private void montarLinhaCores() {
        linhaCorSeta.removeAllViews();
        linhaCorSeta.addView(texto("Cor do ponteiro", 13, Color.WHITE, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, -2, 1f));
        int[] cores = {0xFFFF1A1A, 0xFFFFFFFF, 0xFFFFD21A};   // vermelho, branco e amarelo
        for (final int cor : cores) {
            View bolinha = new View(servico);
            GradientDrawable g = oval(cor);
            boolean escolhida = corSeta() == cor;
            g.setStroke(dp(escolhida ? 3 : 1), escolhida ? 0xFFFF1A1A : 0xFF5A5A6A);
            bolinha.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
            lp.setMargins(dp(6), 0, 0, 0);
            bolinha.setLayoutParams(lp);
            bolinha.setOnClickListener(v -> {
                prefs.edit().putInt("seta_cor", cor).apply();
                montarLinhaCores();
                if (seta != null) seta.invalidate();
            });
            linhaCorSeta.addView(bolinha);
        }
    }

    // Seta desenhada (cor escolhida, contorno vermelho) ou a skin PNG importada
    private class MouseSeta extends View {
        private final Paint pincel = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path caminho = new Path();

        MouseSeta(Context c) {
            super(c);
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            // a janela ocupa a tela toda: desenha a seta na posição atual (sem mover janela)
            int tam = tamanhoSetaPx();
            canvas.save();
            canvas.translate(setaX, setaY);
            if (skin != null) {
                canvas.drawBitmap(skin, null, new Rect(0, 0, tam, tam), pincel);
                canvas.restore();
                return;
            }
            float h = tam;
            caminho.reset();
            caminho.moveTo(0, 0);
            caminho.lineTo(0, h * 0.82f);
            caminho.lineTo(h * 0.22f, h * 0.64f);
            caminho.lineTo(h * 0.42f, h * 0.98f);
            caminho.lineTo(h * 0.60f, h * 0.90f);
            caminho.lineTo(h * 0.40f, h * 0.56f);
            caminho.lineTo(h * 0.74f, h * 0.56f);
            caminho.close();
            pincel.setStyle(Paint.Style.FILL);
            pincel.setColor(corSeta());
            canvas.drawPath(caminho, pincel);
            float d = getResources().getDisplayMetrics().density;
            pincel.setStyle(Paint.Style.STROKE);
            pincel.setStrokeWidth(d * 1.5f);
            pincel.setColor(0xFFFF1A1A);
            canvas.drawPath(caminho, pincel);
            canvas.restore();
        }
    }

    // Arrastar a janela do menu; se não moveu, executa aoToque
    private class Arrasto implements View.OnTouchListener {
        private final Runnable aoToque;
        private float x0, y0;
        private int px0, py0;
        private boolean moveu;

        Arrasto(Runnable aoToque) {
            this.aoToque = aoToque;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    px0 = menuPar.x;
                    py0 = menuPar.y;
                    moveu = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moveu = true;
                    if (moveu) {
                        menuPar.x = px0 + (int) dx;
                        menuPar.y = py0 + (int) dy;
                        atualizarMenu();
                        // com a central fechada, o botão E guarda onde você deixou
                        if (menuPar.gravity == (Gravity.TOP | Gravity.START)) {
                            xFechado = menuPar.x;
                            yFechado = menuPar.y;
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moveu && aoToque != null) aoToque.run();
                    return true;
            }
            return false;
        }
    }

    // ---------- Edição do HUD: Salvar grava; X sem salvar descarta ----------

    // Como estava o HUD quando entrou em Editar HUD (para descartar se fechar sem salvar)
    private java.util.Map<String, Object> instantaneoHud;

    private void iniciarEdicao() {
        instantaneoHud = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (ehChaveHud(e.getKey())) instantaneoHud.put(e.getKey(), e.getValue());
        }
    }

    private void cancelarEdicao() {
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : new ArrayList<>(prefs.getAll().keySet())) {
            if (ehChaveHud(k)) ed.remove(k);
        }
        if (instantaneoHud != null) {
            for (java.util.Map.Entry<String, Object> e : instantaneoHud.entrySet()) {
                Object v = e.getValue();
                if (v instanceof Integer) ed.putInt(e.getKey(), (Integer) v);
                else if (v instanceof String) ed.putString(e.getKey(), (String) v);
            }
        }
        ed.apply();
        instantaneoHud = null;
        setEdicao(false);
        redesenharBolhas();
    }

    // ---------- Botão E e cartão da central ----------

    // Ícone do menu: é o mesmo ícone do app (o que aparece na tela inicial)
    private LinearLayout criarBotaoE() {
        ImageView t = new ImageView(servico);
        t.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            t.setImageDrawable(servico.getPackageManager().getApplicationIcon(servico.getPackageName()));
        } catch (android.content.pm.PackageManager.NameNotFoundException erro) {
            t.setImageResource(android.R.drawable.sym_def_app_icon);
        }
        LinearLayout caixa = new LinearLayout(servico);
        caixa.addView(t, new LinearLayout.LayoutParams(dp(56), dp(56)));
        t.setOnTouchListener(new Arrasto(() -> abrirCartao(true)));
        return caixa;
    }

    // Mostra o ícone do menu (usado por Jogar com mapeador). O F1 continua alternando.
    void mostrarIcone(boolean v) {
        if (menuRaiz == null) return;
        menuRaiz.setVisibility(v ? View.VISIBLE : View.GONE);
        atualizarMenu();
        atualizarCaptura();
    }

    // F1: mostra ou esconde o ícone do menu. Ao esconder, a central fecha junto.
    void alternarIcone() {
        if (menuRaiz == null) return;
        if (menuRaiz.getVisibility() == View.VISIBLE) {
            if (cartaoAberto()) abrirCartao(false);
            menuRaiz.setVisibility(View.GONE);
        } else {
            menuRaiz.setVisibility(View.VISIBLE);
        }
        atualizarMenu();
        atualizarCaptura();
    }

    private void abrirCartao(boolean abrir) {
        if (abrir) {
            // Guarda onde estava o botão E e abre a central no topo, no meio da tela
            xFechado = menuPar.x;
            yFechado = menuPar.y;
            menuPar.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            menuPar.x = 0;
            menuPar.y = dp(8);
        } else {
            fecharColar();
            // Fechou a central: sai do modo editar, senão a janela continua tocável e engole o clique do mouse
            if (editando) setEdicao(false);
            // Volta o botão E para onde a central estava quando foi fechada (inclusive se você arrastou a central)
            int[] pos = new int[2];
            cartao.getLocationOnScreen(pos);
            xFechado = pos[0];
            yFechado = pos[1];
            menuPar.gravity = Gravity.TOP | Gravity.START;
            menuPar.x = xFechado;
            menuPar.y = yFechado;
        }
        botaoE.setVisibility(abrir ? View.GONE : View.VISIBLE);
        cartao.setVisibility(abrir ? View.VISIBLE : View.GONE);
        if (abrir) mostrarPagina(paginaPrincipal);
        atualizarMenu();
        atualizarCaptura();
    }

    private LinearLayout criarCartao() {
        LinearLayout c = new LinearLayout(servico);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(10), dp(12), dp(12));
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(0xF2141420);
        fundo.setCornerRadius(dp(18));
        fundo.setStroke(dp(1), 0xFF2E2E3C);
        c.setBackground(fundo);
        c.setLayoutParams(new LinearLayout.LayoutParams(dp(LARGURA_CARTAO), -2));

        // Cabeçalho: arrastável pelo título
        LinearLayout cabecalho = new LinearLayout(servico);
        cabecalho.setOrientation(LinearLayout.HORIZONTAL);
        cabecalho.setGravity(Gravity.CENTER_VERTICAL);
        cabecalho.setPadding(dp(2), dp(2), dp(2), dp(10));
        TextView marca = texto("E", 15, Color.WHITE, Typeface.BOLD);
        marca.setGravity(Gravity.CENTER);
        marca.setBackground(oval(0xFFE5233A));
        LinearLayout textos = new LinearLayout(servico);
        textos.setOrientation(LinearLayout.VERTICAL);
        textos.addView(texto("Mouse Pro", 16, Color.WHITE, Typeface.BOLD));
        textos.addView(texto("Central do HUD", 11, 0xFF8A8A99, Typeface.NORMAL));
        TextView fechar = texto("×", 22, 0xFF8A8A99, Typeface.NORMAL);
        fechar.setPadding(dp(10), 0, dp(4), 0);
        fechar.setOnClickListener(v -> {
            // Fechar no X sem Salvar descarta o que foi mexido no HUD e sai do modo editar
            if (editando) cancelarEdicao();
            abrirCartao(false);
        });
        cabecalho.addView(marca, new LinearLayout.LayoutParams(dp(32), dp(32)));
        LinearLayout.LayoutParams lpTextos = new LinearLayout.LayoutParams(0, -2, 1f);
        lpTextos.leftMargin = dp(10);
        cabecalho.addView(textos, lpTextos);
        cabecalho.addView(fechar);
        cabecalho.setOnTouchListener(new Arrasto(null));
        c.addView(cabecalho);

        // Páginas
        paginaPrincipal = pagina(null, null, c);
        paginaPrincipal.addView(tile("Editar HUD", "Mover teclas, vista e joystick", () -> {
            iniciarEdicao();
            mostrarPagina(paginaHud);
        }));
        LinearLayout fpsTile = tile("Contador de FPS", "", this::alternarFps);
        txtFps = (TextView) fpsTile.getChildAt(1);
        paginaPrincipal.addView(fpsTile);
        paginaPrincipal.addView(tile("Ajustes", "Opacidade e tamanho das teclas",
                () -> mostrarPagina(paginaAjustes)));
        paginaPrincipal.addView(tile("Fechar mapeador", "Remove a central e as teclas da tela",
                () -> servico.fecharOverlay()));

        paginaHud = pagina("Editar HUD", paginaPrincipal, c);
        paginaHud.addView(texto("Arraste as bolinhas. Toque 2 vezes numa bolinha para configurar. "
                        + "Toque em Salvar para deixar fixas.",
                11, 0xFF8A8A99, Typeface.NORMAL));
        paginaHud.addView(tile("Adicionar tecla", "Escolha a tecla na lista", () -> {
            montarTeclas();
            mostrarPagina(paginaTeclas);
        }));
        paginaHud.addView(tile("Adicionar vista", "Sensibilidade e aceleração do mouse", this::adicionarVista));
        paginaHud.addView(tile("Adicionar joystick", "Movimento com W A S D", this::adicionarJoystick));
        paginaHud.addView(tile("Salvar", "Guarda o HUD no perfil em uso e trava as posições", () -> {
            salvarPerfilAtivo();
            instantaneoHud = null;
            setEdicao(false);
        }));
        paginaHud.addView(tile("Ver perfil", "Perfis 1, 2 e 3", () -> mostrarPagina(paginaPerfil)));
        paginaHud.addView(tile("Limpar HUD", "Apaga teclas, joystick e vista deste perfil (volta ao padrão limpo)", () -> {
            aplicarDados("");
            redesenharBolhas();
            toast("HUD limpo. Toque em Salvar para gravar no perfil.");
        }));

        paginaTeclas = pagina("Adicionar tecla", paginaHud, c);
        paginaTeclas.addView(tile("Apertar no teclado", "Aperte a tecla física agora", this::capturarFisica));
        ScrollView rolagem = new ScrollView(servico);
        conteudoTeclas = new LinearLayout(servico);
        conteudoTeclas.setOrientation(LinearLayout.VERTICAL);
        rolagem.addView(conteudoTeclas);
        paginaTeclas.addView(rolagem, new LinearLayout.LayoutParams(-1, dp(230)));

        paginaConfig = pagina("Tecla", paginaHud, c);
        conteudoConfig = new LinearLayout(servico);
        conteudoConfig.setOrientation(LinearLayout.VERTICAL);
        paginaConfig.addView(conteudoConfig);

        paginaJoy = pagina("Joystick", paginaHud, c);
        conteudoJoy = new LinearLayout(servico);
        conteudoJoy.setOrientation(LinearLayout.VERTICAL);
        paginaJoy.addView(conteudoJoy);

        paginaVista = pagina("Vista", paginaHud, c);
        conteudoVista = new LinearLayout(servico);
        conteudoVista.setOrientation(LinearLayout.VERTICAL);
        paginaVista.addView(conteudoVista);

        paginaPerfil = pagina("Perfis", paginaHud, c);
        for (int n = 1; n <= 3; n++) {
            final int numero = n;
            LinearLayout pt = tile("Perfil " + n, "", () -> selecionarSlot(numero));
            pt.setOnLongClickListener(v -> {
                salvarSlot(numero);
                return true;
            });
            perfilTiles[n - 1] = pt;
            paginaPerfil.addView(pt);

            LinearLayout acoes = new LinearLayout(servico);
            acoes.setOrientation(LinearLayout.HORIZONTAL);
            acoes.addView(pilula("Copiar HUD", () -> copiarHud(numero)));
            acoes.addView(pilula("Compartilhar", () -> compartilharHud(numero)));
            acoes.addView(pilula("Colar HUD", () -> abrirColar(numero)));
            paginaPerfil.addView(acoes);
        }

        // Caixa para colar um código de HUD: abre o teclado para você colar
        caixaColar = new LinearLayout(servico);
        caixaColar.setOrientation(LinearLayout.VERTICAL);
        caixaColar.setVisibility(View.GONE);
        campoColar = new EditText(servico);
        campoColar.setHint("Cole aqui o código do HUD (ED1:...)");
        campoColar.setHintTextColor(0xFF8A8A99);
        campoColar.setTextColor(Color.WHITE);
        campoColar.setTextSize(13);
        campoColar.setBackground(fundoTile());
        campoColar.setPadding(dp(12), dp(10), dp(12), dp(10));
        caixaColar.addView(campoColar);
        LinearLayout botoesColar = new LinearLayout(servico);
        botoesColar.setOrientation(LinearLayout.HORIZONTAL);
        botoesColar.addView(pilula("Aplicar código", this::aplicarColar));
        botoesColar.addView(pilula("Cancelar", this::fecharColar));
        caixaColar.addView(botoesColar);
        paginaPerfil.addView(caixaColar);

        paginaPerfil.addView(texto("Toque para usar o perfil. Perfil vazio começa com o HUD em branco. "
                        + "Segure para sobrescrever com o HUD atual.",
                11, 0xFF8A8A99, Typeface.NORMAL));

        paginaAjustes = pagina("Ajustes", paginaPrincipal, c);
        // Ponteiro: a seta virtual (usada no jogo, no menu e na edição do HUD)
        setaTile = tile("Ícone de ponteiro", textoSeta(), this::alternarSeta);
        paginaAjustes.addView(setaTile);
        paginaAjustes.addView(linhaNum("Velocidade do ponteiro (%)", 10, 300, 10, 0, numPref("seta_vel", 100),
                m -> { }));
        paginaAjustes.addView(linhaNum("Tamanho do ponteiro (dp)", 12, 60, 1, 0, numPref("seta_tam", 26),
                m -> aplicarTamanhoSeta()));
        paginaAjustes.addView(texto("Cor do ponteiro", 13, Color.WHITE, Typeface.BOLD));
        paginaAjustes.addView(novaLinhaCores());
        paginaAjustes.addView(linhaNum("Opacidade do menu (%)", 0, 100, 1, 0, numPref("op_menu", 95),
                m -> aplicarVisual()));
        paginaAjustes.addView(linhaNum("Opacidade dos botões (%)", 0, 100, 1, 0, numPref("op_botoes", 90),
                m -> aplicarVisual()));
        paginaAjustes.addView(linhaNum("Tamanho das teclas (dp)", 34, 90, 1, 0, numPref("tam_teclas", 52),
                m -> aplicarVisual()));
        paginaAjustes.addView(texto("Com opacidade 0 o menu e as teclas ficam invisíveis.",
                11, 0xFF8A8A99, Typeface.NORMAL));
        esconderTile = tile("Esconder ícone com tecla", subEsconder(), this::capturarTeclaEsconder);
        paginaAjustes.addView(esconderTile);
        suspenderTile = tile("Tecla para suspender", subSuspender(), () -> {
            suspensaoPelaVista = false;
            capturarSuspensao();
        });
        paginaAjustes.addView(suspenderTile);
        paginaAjustes.addView(tile("Motor de gestos", prefs.getInt("motor_continuo", 1) == 1
                ? "Contínuo (novo). Toque para usar o atual." : "Atual. Toque para usar o contínuo (novo).", () -> {
            prefs.edit().putInt("motor_continuo", prefs.getInt("motor_continuo", 1) == 1 ? 0 : 1).apply();
            toast("Motor: " + (prefs.getInt("motor_continuo", 1) == 1 ? "contínuo" : "atual") + ". Teste nos botões.");
            reabrir(paginaAjustes);
        }));
        paginaAjustes.addView(texto("Suspenso: o mouse gira a câmera a partir do Vista.",
                11, 0xFF8A8A99, Typeface.NORMAL));
        paginaAjustes.addView(linhaNum("Tamanho do contador de FPS", 10, 48, 1, 0, numPref("fps_tamanho", 14), null));
        paginaAjustes.addView(texto("O tamanho do contador é aplicado ao tocar em Salvar (se ele estiver ligado).",
                11, 0xFF8A8A99, Typeface.NORMAL));
        paginaAjustes.addView(tile("Salvar", "Confirma os ajustes e volta ao menu", () -> {
            if (FpsService.ligado) reiniciarFps();
            mostrarPagina(paginaPrincipal);
        }));

        return c;
    }

    // Cria uma página (com cabeçalho de voltar, se tiver título) e a coloca dentro de "pai"
    private LinearLayout pagina(String titulo, LinearLayout voltarPara, LinearLayout pai) {
        LinearLayout p = new LinearLayout(servico);
        p.setOrientation(LinearLayout.VERTICAL);
        if (titulo != null) {
            LinearLayout linha = new LinearLayout(servico);
            linha.setOrientation(LinearLayout.HORIZONTAL);
            linha.setGravity(Gravity.CENTER_VERTICAL);
            linha.setPadding(0, 0, 0, dp(8));
            if (voltarPara != null) {
                TextView seta = texto("‹ Voltar", 13, 0xFFFF1A1A, Typeface.BOLD);
                seta.setPadding(0, dp(4), dp(12), dp(4));
                seta.setOnClickListener(v -> mostrarPagina(voltarPara));
                linha.addView(seta);
            }
            linha.addView(texto(titulo, 15, Color.WHITE, Typeface.BOLD));
            p.addView(linha);
        }
        p.setVisibility(View.GONE);
        pai.addView(p);
        todasPaginas.add(p);
        return p;
    }

    private void mostrarPagina(LinearLayout p) {
        for (LinearLayout q : todasPaginas) q.setVisibility(q == p ? View.VISIBLE : View.GONE);
        if (p == paginaPrincipal) atualizarTxtFps();
        // Editar HUD (e o gabarito do teclado, que também edita as teclas): as bolinhas precisam receber o toque
        setEdicao(p == paginaHud || p == paginaTeclas);
        if (p == paginaPerfil) atualizarPerfis();
        if (p == paginaAjustes) recarregarSeta();   // pega a skin importada, se acabou de importar
        if (p != paginaPerfil) fecharColar();
        atualizarMenu();
    }

    private void reabrir(LinearLayout p) {
        abrirCartao(true);
        mostrarPagina(p);
    }

    // ---------- Componentes visuais ----------

    private GradientDrawable fundoTile() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1F1F2B);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0xFF2E2E3C);
        return g;
    }

    private GradientDrawable fundoBranco() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFFFFFF);
        g.setCornerRadius(dp(12));
        return g;
    }

    private GradientDrawable oval(int cor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(cor);
        return g;
    }

    // Botão de opção: título em cima, subtítulo embaixo
    private LinearLayout tile(String titulo, String sub, Runnable acao) {
        LinearLayout t = new LinearLayout(servico);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setBackground(fundoTile());
        t.setTag("tile");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        t.setLayoutParams(lp);
        t.addView(texto(titulo, 14, Color.WHITE, Typeface.BOLD));
        t.addView(texto(sub, 11, 0xFF8A8A99, Typeface.NORMAL));
        if (acao != null) t.setOnClickListener(v -> acao.run());
        efeitoToque(t);
        return t;
    }

    // Opção pequena em linha (tipo de toque, lista de teclas)
    private TextView chip(String s, boolean sel, Runnable acao) {
        TextView t = texto(s, 12, sel ? 0xFF111111 : Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(sel ? fundoBranco() : fundoTile());
        t.setTag(sel ? "chip-sel" : "chip");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        t.setLayoutParams(lp);
        if (acao != null) t.setOnClickListener(v -> acao.run());
        efeitoToque(t);
        return t;
    }

    // Ao tocar, o item fica branco (e volta ao normal ao soltar)
    private void efeitoToque(View v) {
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) pintar(v, true);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) pintar(v, false);
            return false;
        });
    }

    private void pintar(View v, boolean destaque) {
        String t = String.valueOf(v.getTag());
        boolean on = destaque || t.endsWith("-sel");
        if (v instanceof LinearLayout) {
            LinearLayout l = (LinearLayout) v;
            l.setBackground(on ? fundoBranco() : fundoTile());
            for (int i = 0; i < l.getChildCount(); i++) {
                View f = l.getChildAt(i);
                if (f instanceof TextView) {
                    ((TextView) f).setTextColor(on ? (i == 0 ? 0xFF111111 : 0xFF444455)
                            : (i == 0 ? Color.WHITE : 0xFF8A8A99));
                }
            }
        } else if (t.startsWith("botao")) {
            v.setBackground(oval(on ? 0xFFFFFFFF : 0xFF2A2A3A));
            ((TextView) v).setTextColor(on ? 0xFF111111 : Color.WHITE);
        } else {
            v.setBackground(on ? fundoBranco() : fundoTile());
            ((TextView) v).setTextColor(on ? 0xFF111111 : Color.WHITE);
        }
    }

    private TextView botaoAjuste(String s) {
        TextView t = texto(s, 18, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(oval(0xFF2A2A3A));
        t.setTag("botao");
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        return t;
    }

    // Botão + ou -: um toque mexe 1 passo; segurando, repete e acelera
    private void segurarParaRepetir(final TextView v, final Acao acao) {
        final long[] inicio = new long[1];
        final Runnable[] repetir = new Runnable[1];
        repetir[0] = () -> {
            long t = System.currentTimeMillis() - inicio[0];
            int mult = t > 2000 ? 10 : t > 800 ? 5 : 1;
            acao.rodar(mult);
            long intervalo = t < 800 ? 150 : t < 2000 ? 80 : 40;
            tela.postDelayed(repetir[0], intervalo);
        };
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pintar(v, true);
                    inicio[0] = System.currentTimeMillis();
                    acao.rodar(1);
                    tela.postDelayed(repetir[0], 350);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pintar(v, false);
                    tela.removeCallbacks(repetir[0]);
                    return true;
            }
            return true;
        });
    }

    // Linha com nome, valor e botões - e +. "casas" = 1 mostra com uma casa decimal (0,1 em 0,1).
    private LinearLayout linhaNum(String titulo, final int min, final int max, final int passo, final int casas,
                                  final Num n, final Acao depois) {
        LinearLayout linha = new LinearLayout(servico);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        linha.setPadding(dp(12), dp(8), dp(8), dp(8));
        linha.setBackground(fundoTile());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        linha.setLayoutParams(lp);

        linha.addView(texto(titulo, 13, Color.WHITE, Typeface.BOLD), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView val = texto(formatar(n.ler(), casas), 14, 0xFFFF1A1A, Typeface.BOLD);
        val.setGravity(Gravity.CENTER);
        val.setMinWidth(dp(56));
        TextView menos = botaoAjuste("-");
        TextView mais = botaoAjuste("+");
        segurarParaRepetir(menos, mult -> {
            int nv = Math.max(min, n.ler() - passo * mult);
            n.gravar(nv);
            val.setText(formatar(nv, casas));
            if (depois != null) depois.rodar(mult);
        });
        segurarParaRepetir(mais, mult -> {
            int nv = Math.min(max, n.ler() + passo * mult);
            n.gravar(nv);
            val.setText(formatar(nv, casas));
            if (depois != null) depois.rodar(mult);
        });
        linha.addView(menos);
        linha.addView(val);
        linha.addView(mais);
        return linha;
    }

    private static String formatar(int v, int casas) {
        if (casas == 1) return String.format(Locale.forLanguageTag("pt-BR"), "%.1f", v / 10f);
        return String.valueOf(v);
    }

    private Num numPref(final String chave, final int padrao) {
        return new Num() {
            public int ler() {
                return prefs.getInt(chave, padrao);
            }

            public void gravar(int v) {
                prefs.edit().putInt(chave, v).apply();
            }
        };
    }

    // Campos da tecla selecionada: 0 = atraso, 1 = duração, 2 = delay, 3 = intervalo da repetição
    private Num numTecla(final int campo) {
        return new Num() {
            public int ler() {
                MapeadorService.Config c = lerTecla(teclaSel);
                if (c == null) return 0;
                return (int) (campo == 0 ? c.atraso : campo == 1 ? c.duracao : campo == 2 ? c.depois : c.intervalo);
            }

            public void gravar(int v) {
                MapeadorService.Config c = lerTecla(teclaSel);
                if (c == null) return;
                if (campo == 0) c.atraso = v;
                else if (campo == 1) c.duracao = v;
                else if (campo == 2) c.depois = v;
                else c.intervalo = v;
                gravarTecla(teclaSel, c);
            }
        };
    }

    // Tamanho do joystick, em dp (o arquivo guarda o raio em px)
    private Num numJoy() {
        return new Num() {
            public int ler() {
                float[] j = lerNums(prefs.getString("joy", null), 3);
                return j == null ? 60 : Math.round(j[2] / densidade);
            }

            public void gravar(int v) {
                float[] j = lerNums(prefs.getString("joy", null), 3);
                if (j == null) return;
                prefs.edit().putString("joy", (int) j[0] + "|" + (int) j[1] + "|" + dp(v)).apply();
            }
        };
    }

    private String nomeTecla(int codigo) {
        if (codigo >= MapeadorService.MOUSE_1 && codigo <= MapeadorService.MOUSE_5) {
            return MapeadorService.nomeDoBotao(codigo);
        }
        String n = KeyEvent.keyCodeToString(codigo).replace("KEYCODE_", "");
        return n.replace("SHIFT_LEFT", "SHIFT").replace("CTRL_LEFT", "CTRL").replace("ALT_LEFT", "ALT")
                .replace("CAPS_LOCK", "CAPS").replace("DPAD_", "").replace("ESCAPE", "ESC")
                .replace("GRAVE", "~");
    }

    private String nomeOuNada(int codigo) {
        return codigo < 0 ? "nenhuma" : nomeTecla(codigo);
    }

    private TextView texto(String s, int tamanho, int cor, int estilo) {
        TextView t = new TextView(servico);
        t.setText(s);
        t.setTextColor(cor);
        t.setTextSize(tamanho);
        t.setTypeface(null, estilo);
        return t;
    }

    private void toast(String s) {
        Toast.makeText(servico, s, Toast.LENGTH_SHORT).show();
    }

    private void atualizarTxtFps() {
        if (txtFps != null) {
            txtFps.setText(prefs.getBoolean("fps_on", true) ? "Ligado. Toque para desligar." : "Desligado. Toque para ligar.");
        }
    }

    // Opacidade do menu e tamanho/opacidade das bolinhas
    private void aplicarVisual() {
        if (cartao != null) cartao.setAlpha(prefs.getInt("op_menu", 95) / 100f);
        if (camada != null) redesenharBolhas();
    }

    private void setEdicao(boolean v) {
        editando = v;
        camadaPar.flags = BASE | (editando ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        janelas.updateViewLayout(camada, camadaPar);
    }

    // ---------- Teclas ----------

    private boolean jaTem(int codigo) {
        return prefs.getString(MapeadorService.PREFIXO + codigo, null) != null;
    }

    private void montarTeclas() {
        conteudoTeclas.removeAllViews();
        for (int i = 0; i < TECLAS.size(); i += 5) {
            LinearLayout linha = new LinearLayout(servico);
            linha.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 5, TECLAS.size()); j++) {
                final int codigo = TECLAS.get(j);
                linha.addView(chip(nomeTecla(codigo), jaTem(codigo), () -> adicionarTecla(codigo)));
            }
            conteudoTeclas.addView(linha);
        }
    }

    // Tecla nova aparece limpa no centro da tela
    private void adicionarTecla(int codigo) {
        if (jaTem(codigo)) {
            toast("A tecla " + nomeTecla(codigo) + " já está no HUD.");
            return;
        }
        prefs.edit().putString(MapeadorService.PREFIXO + codigo,
                "tap|" + (telaLarg / 2) + "|" + (telaAlt / 2) + "|0|5|0|0|100").apply();
        // não entra no modo de edição: a camada fica sem tocar a tela, para o mouse continuar funcionando
        redesenharBolhas();
        montarTeclas();
        toast("Tecla " + nomeTecla(codigo) + " adicionada. Para mover, use Editar HUD.");
    }

    private void capturarFisica() {
        trocandoDe = NENHUM;
        alvoCaptura = null;
        aguardandoTecla = true;
        abrirCartao(false);
        toast("Aperte a tecla no teclado agora.");
    }

    // Chamado pelo serviço quando você aperta uma tecla enquanto aguardandoTecla
    void tecla(int codigo) {
        aguardandoTecla = false;

        if (capturandoSuspensao) {
            capturandoSuspensao = false;
            prefs.edit().putInt("suspender_tecla", codigo).remove("suspender_mouse").apply();
            if (suspenderTile != null) ((TextView) suspenderTile.getChildAt(1)).setText(subSuspender());
            toast("Suspender Vista: " + nomeTecla(codigo) + ".");
            voltarAposSuspensao();
            return;
        }

        if (capturandoJoy != null) {
            String chave = capturandoJoy;
            capturandoJoy = null;
            String[] todas = {"joy_w", "joy_a", "joy_s", "joy_d"};
            for (String outra : todas) {
                if (!outra.equals(chave) && prefs.getInt(outra, -1) == codigo) {
                    toast("A tecla " + nomeTecla(codigo) + " já é de outra direção.");
                    montarJoy();
                    reabrir(paginaJoy);
                    return;
                }
            }
            prefs.edit().putInt(chave, codigo).apply();
            toast("Tecla salva: " + nomeTecla(codigo) + ".");
            montarJoy();
            reabrir(paginaJoy);
            return;
        }

        if (capturandoEsconder) {
            capturandoEsconder = false;
            prefs.edit().putInt("tecla_esconder", codigo).apply();
            if (esconderTile != null) ((TextView) esconderTile.getChildAt(1)).setText(subEsconder());
            toast("Tecla para esconder o HUD: " + nomeTecla(codigo) + ".");
            reabrir(paginaAjustes);
            return;
        }

        if (alvoCaptura != null) {
            prefs.edit().putInt(alvoCaptura, codigo).apply();
            alvoCaptura = null;
            toast("Tecla salva: " + nomeTecla(codigo) + ".");
            montarVista();
            reabrir(paginaVista);
            return;
        }

        if (trocandoDe != NENHUM) {
            int antiga = trocandoDe;
            trocandoDe = NENHUM;
            if (antiga == codigo) {
                toast("Mesma tecla. Nada mudou.");
            } else if (jaTem(codigo)) {
                toast("A tecla " + nomeTecla(codigo) + " já está no HUD.");
            } else {
                String valor = prefs.getString(MapeadorService.PREFIXO + antiga, null);
                if (valor != null) {
                    prefs.edit().remove(MapeadorService.PREFIXO + antiga)
                            .putString(MapeadorService.PREFIXO + codigo, valor).apply();
                    teclaSel = codigo;
                    toast("Tecla trocada para " + nomeTecla(codigo) + ".");
                }
            }
            redesenharBolhas();
            montarConfig();
            reabrir(paginaConfig);
            return;
        }

        adicionarTecla(codigo);
        reabrir(paginaTeclas);
    }

    private void iniciarTroca() {
        if (teclaSel == NENHUM) return;
        trocandoDe = teclaSel;
        alvoCaptura = null;
        aguardandoTecla = true;
        abrirCartao(false);
        toast("Aperte a nova tecla para trocar " + nomeTecla(teclaSel) + ".");
    }

    // Opções de uma tecla: tipo de toque, atraso, duração, delay, repetição, trocar e apagar
    private void montarConfig() {
        conteudoConfig.removeAllViews();
        MapeadorService.Config c = lerTecla(teclaSel);
        if (c == null) return;
        conteudoConfig.addView(texto("Tecla " + nomeTecla(teclaSel), 13, 0xFFFF1A1A, Typeface.BOLD));
        conteudoConfig.addView(texto("Tipo de toque", 11, 0xFF8A8A99, Typeface.NORMAL));
        LinearLayout tipos = new LinearLayout(servico);
        tipos.setOrientation(LinearLayout.HORIZONTAL);
        tipos.addView(chip("Toque", c.modo.equals("tap"), () -> setModo("tap")));
        tipos.addView(chip("Segurar", c.modo.equals("hold"), () -> setModo("hold")));
        tipos.addView(chip("Macro", c.modo.equals("macro"), () -> setModo("macro")));
        conteudoConfig.addView(tipos);
        if (!c.modo.equals("hold")) {
            conteudoConfig.addView(tile("Adicionar toque ao soltar",
                    c.aoSoltar ? "Ligado: o toque só funciona quando você soltar a tecla" : "Desligado", () -> {
                MapeadorService.Config x = lerTecla(teclaSel);
                if (x == null) return;
                x.aoSoltar = !x.aoSoltar;
                gravarTecla(teclaSel, x);
                montarConfig();
            }));
        }
        conteudoConfig.addView(linhaNum("Atraso (ms)", 0, 1000, 1, 0, numTecla(0), null));
        conteudoConfig.addView(linhaNum("Duração do toque (ms)", 1, 5000, 1, 0, numTecla(1), null));
        conteudoConfig.addView(linhaNum("Delay entre toques (ms)", 0, 1000, 1, 0, numTecla(2), null));
        if (c.modo.equals("macro")) {
            conteudoConfig.addView(tile("Repetir enquanto segura", c.repetir ? "Ligado" : "Desligado", () -> {
                MapeadorService.Config x = lerTecla(teclaSel);
                if (x == null) return;
                x.repetir = !x.repetir;
                gravarTecla(teclaSel, x);
                montarConfig();
            }));
            conteudoConfig.addView(linhaNum("Duração da repetição (ms)", 20, 2000, 1, 0, numTecla(3), null));
        }
        conteudoConfig.addView(tile("Trocar tecla", "Aperte a nova tecla no teclado", this::iniciarTroca));
        conteudoConfig.addView(tile("Apagar tecla", "Remove a bolinha do HUD", () -> {
            prefs.edit().remove(MapeadorService.PREFIXO + teclaSel).apply();
            redesenharBolhas();
            mostrarPagina(paginaHud);
        }));
    }

    private void setModo(String modo) {
        MapeadorService.Config c = lerTecla(teclaSel);
        if (c == null) return;
        c.modo = modo;
        gravarTecla(teclaSel, c);
        redesenharBolhas();
        montarConfig();
    }

    // ---------- Joystick ----------

    private void adicionarJoystick() {
        if (prefs.getString("joy", null) != null) {
            toast("Já existe um joystick. Toque 2 vezes nele para configurar.");
            return;
        }
        prefs.edit().putString("joy", (telaLarg / 4) + "|" + (telaAlt * 3 / 4) + "|" + dp(60)).apply();
        setEdicao(true);
        redesenharBolhas();
        toast("Joystick adicionado. Arraste e toque 2 vezes para configurar.");
    }

    private void montarJoy() {
        conteudoJoy.removeAllViews();

        // Tamanho: barra (também dá para arrastar as 4 alças do próprio joystick)
        conteudoJoy.addView(texto("Tamanho", 13, Color.WHITE, Typeface.BOLD));
        final TextView valorJoy = texto(numJoy().ler() + " dp", 13, 0xFFFF1A1A, Typeface.BOLD);
        valorJoy.setGravity(Gravity.END);
        conteudoJoy.addView(valorJoy);
        SeekBar barraJoy = new SeekBar(servico);
        barraJoy.setMax(250 - 20);
        barraJoy.setProgress(numJoy().ler() - 20);
        barraJoy.setProgressTintList(ColorStateList.valueOf(0xFFFF1A1A));
        barraJoy.setThumbTintList(ColorStateList.valueOf(0xFFFF1A1A));
        barraJoy.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int pr, boolean usuario) {
                if (!usuario) return;
                numJoy().gravar(pr + 20);
                valorJoy.setText((pr + 20) + " dp");
                redesenharBolhas();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        conteudoJoy.addView(barraJoy);
        conteudoJoy.addView(texto("Também dá para arrastar as 4 bolinhas vermelhas na borda do joystick (com o HUD em edição).",
                11, 0xFF8A8A99, Typeface.NORMAL));

        // Teclas de andar: podem ser trocadas
        conteudoJoy.addView(texto("Teclas de andar", 13, Color.WHITE, Typeface.BOLD));
        conteudoJoy.addView(teclaJoy("Cima", "joy_w", KeyEvent.KEYCODE_W));
        conteudoJoy.addView(teclaJoy("Esquerda", "joy_a", KeyEvent.KEYCODE_A));
        conteudoJoy.addView(teclaJoy("Baixo", "joy_s", KeyEvent.KEYCODE_S));
        conteudoJoy.addView(teclaJoy("Direita", "joy_d", KeyEvent.KEYCODE_D));
        conteudoJoy.addView(tile("Restaurar W A S D", "Volta as teclas padrão", () -> {
            prefs.edit().remove("joy_w").remove("joy_a").remove("joy_s").remove("joy_d").apply();
            montarJoy();
        }));
        conteudoJoy.addView(texto("Com o joystick ligado, essas teclas não passam para o jogo.",
                11, 0xFF8A8A99, Typeface.NORMAL));

        conteudoJoy.addView(tile("Apagar joystick", "Remove o joystick da tela", () -> {
            prefs.edit().remove("joy").apply();
            redesenharBolhas();
            mostrarPagina(paginaHud);
        }));
    }

    private LinearLayout teclaJoy(final String nome, final String chave, final int padrao) {
        int k = prefs.getInt(chave, padrao);
        return tile(nome, nomeTecla(k) + " (toque para trocar)", () -> {
            capturandoJoy = chave;
            alvoCaptura = null;
            trocandoDe = NENHUM;
            aguardandoTecla = true;
            abrirCartao(false);
            toast("Aperte a nova tecla para " + nome.toLowerCase(Locale.ROOT) + ".");
        });
    }

    // ---------- Vista ----------

    private void adicionarVista() {
        if (prefs.getString("vista", null) == null) {
            prefs.edit().putString("vista", (telaLarg * 3 / 4) + "|" + (telaAlt / 2)).apply();
            redesenharBolhas();
        }
        setEdicao(true);
        montarVista();
        reabrir(paginaVista);
    }

    private void montarVista() {
        conteudoVista.removeAllViews();
        conteudoVista.addView(texto("Segure a tecla ou botão escolhido para suspender. Enquanto suspenso, "
                        + "o mouse gira a câmera a partir do Vista.",
                11, 0xFF8A8A99, Typeface.NORMAL));
        conteudoVista.addView(tile("Tecla para suspender", subSuspender(), () -> {
            suspensaoPelaVista = true;
            capturarSuspensao();
        }));
        conteudoVista.addView(linhaNum("Sensibilidade X (%)", 10, 2000, 1, 0, numPref("vista_sensx", 500), null));
        conteudoVista.addView(linhaNum("Sensibilidade Y (%)", 10, 2000, 1, 0, numPref("vista_sensy", 500), null));
        conteudoVista.addView(tile("Apagar vista", "Remove a vista da tela", () -> {
            prefs.edit().remove("vista").apply();
            redesenharBolhas();
            mostrarPagina(paginaHud);
        }));
    }

    private void aguardarCaptura(String chave) {
        trocandoDe = NENHUM;
        alvoCaptura = chave;
        aguardandoTecla = true;
        abrirCartao(false);
        toast("Aperte a tecla no teclado agora.");
    }

    // ---------- Bolinhas ----------

    private void abrirBolha(int id) {
        if (id == JOY) {
            montarJoy();
            reabrir(paginaJoy);
        } else if (id == VISTA) {
            montarVista();
            reabrir(paginaVista);
        } else {
            teclaSel = id;
            montarConfig();
            reabrir(paginaConfig);
        }
    }

    private void redesenharBolhas() {
        if (camada == null) return;
        camada.removeAllViews();
        guia = null;
        float alpha = prefs.getInt("op_botoes", 90) / 100f;
        int tam = dp(prefs.getInt("tam_teclas", 52));

        float[] j = lerNums(prefs.getString("joy", null), 3);
        if (j != null) {
            addBolha(JOY, j[0], j[1], (int) (j[2] * 2), alpha, "WASD", 0x33FF1A1A, 0xCCFF1A1A);
        }
        float[] v = lerNums(prefs.getString("vista", null), 2);
        if (v != null) {
            addBolha(VISTA, v[0], v[1], tam, alpha, "VISTA", 0xCC2A2A3A, 0xFFFFFFFF);
        }
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!e.getKey().startsWith(MapeadorService.PREFIXO)) continue;
            int codigo;
            try {
                codigo = Integer.parseInt(e.getKey().substring(MapeadorService.PREFIXO.length()));
            } catch (NumberFormatException erro) {
                continue;
            }
            MapeadorService.Config c = MapeadorService.Config.ler(String.valueOf(e.getValue()));
            if (c == null) continue;
            int cor = c.modo.equals("hold") ? 0xCCB3142B : c.modo.equals("macro") ? 0xCC3A3A4A : 0xCCFF1A1A;
            addBolha(codigo, c.x, c.y, tam, alpha, nomeTecla(codigo), cor, 0xFFFFFFFF);
        }
    }

    private void addBolha(int id, float cx, float cy, int tam, float alpha, String rotulo, int cor, int borda) {
        TextView t = texto(rotulo, rotulo.length() > 4 ? 9 : 11, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = oval(cor);
        g.setStroke(dp(2), borda);
        t.setBackground(g);
        t.setAlpha(alpha);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tam, tam);
        lp.leftMargin = (int) cx - tam / 2;
        lp.topMargin = (int) cy - tam / 2;
        if (id == JOY) {
            // Joystick: uma view só desenha anel, trajeto do analógico e cruz, então tudo se move junto
            JoyView joy = new JoyView(camada.getContext());
            joy.setAlpha(alpha);
            joy.setOnTouchListener(new ToqueBolha(id));
            camada.addView(joy, lp);
        } else {
            t.setOnTouchListener(new ToqueBolha(id));
            camada.addView(t, lp);
        }
    }

    // Linhas de centro que aparecem enquanto você arrasta uma bolinha (ajudam a alinhar)
    private View guia;

    private void mostrarGuia(float cx, float cy) {
        if (camada == null) return;
        if (guia == null) {
            guia = new GuiaView(camada.getContext());
            camada.addView(guia, 0, new FrameLayout.LayoutParams(-1, -1));
        }
        ((GuiaView) guia).cx = cx;
        ((GuiaView) guia).cy = cy;
        guia.invalidate();
    }

    private void esconderGuia() {
        if (guia != null && camada != null) camada.removeView(guia);
        guia = null;
    }

    private class GuiaView extends View {
        float cx, cy;
        private final Paint pincel = new Paint(Paint.ANTI_ALIAS_FLAG);

        GuiaView(Context c) {
            super(c);
            pincel.setColor(0x99FF1A1A);
            pincel.setStrokeWidth(densidade);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawLine(0, cy, getWidth(), cy, pincel);
            canvas.drawLine(cx, 0, cx, getHeight(), pincel);
        }
    }

    // Desenho do joystick: anel externo (área de controle), círculo do trajeto do analógico e cruz no centro
    private class JoyView extends View {
        private final Paint pincel = new Paint(Paint.ANTI_ALIAS_FLAG);

        JoyView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = getWidth() / 2f - densidade;
            // área do joystick
            pincel.setStyle(Paint.Style.FILL);
            pincel.setColor(0x33FF1A1A);
            canvas.drawCircle(cx, cy, r, pincel);
            pincel.setStyle(Paint.Style.STROKE);
            pincel.setStrokeWidth(densidade * 2f);
            pincel.setColor(0xCCFF1A1A);
            canvas.drawCircle(cx, cy, r, pincel);
            // trajeto do analógico (até onde o dedo vai)
            pincel.setStrokeWidth(densidade);
            pincel.setColor(0x66FFFFFF);
            canvas.drawCircle(cx, cy, r * 0.8f, pincel);
            // cruz no centro
            pincel.setStrokeWidth(densidade * 1.5f);
            pincel.setColor(0xCCFFFFFF);
            canvas.drawLine(cx - r * 0.5f, cy, cx + r * 0.5f, cy, pincel);
            canvas.drawLine(cx, cy - r * 0.5f, cx, cy + r * 0.5f, pincel);
            // 4 pontos nas bordas do anel (como na referência)
            pincel.setStyle(Paint.Style.FILL);
            pincel.setColor(0xCCFF1A1A);
            float ponto = densidade * 4f;
            canvas.drawCircle(cx, cy - r, ponto, pincel);
            canvas.drawCircle(cx, cy + r, ponto, pincel);
            canvas.drawCircle(cx - r, cy, ponto, pincel);
            canvas.drawCircle(cx + r, cy, ponto, pincel);
            pincel.setColor(0xCCFFFFFF);
            canvas.drawCircle(cx, cy, densidade * 2.5f, pincel);
        }
    }

    // Arrastar a bolinha (no modo de edição). Toque 2 vezes abre as opções dela.
    private class ToqueBolha implements View.OnTouchListener {
        private final int id;
        private float x0, y0;
        private int m0x, m0y;
        private boolean moveu;
        private boolean redimensionando;
        private float cxS, cyS;   // centro do joystick na tela durante o redimensionamento

        ToqueBolha(int id) {
            this.id = id;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            if (!editando) return false;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    m0x = lp.leftMargin;
                    m0y = lp.topMargin;
                    moveu = false;
                    // Joystick: tocar numa das 4 alças da borda muda o tamanho (o centro fica parado)
                    redimensionando = id == JOY && pertoDaAlca(v, e);
                    if (redimensionando) {
                        cxS = lp.leftMargin + lp.width / 2f;
                        cyS = lp.topMargin + lp.height / 2f;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (redimensionando) {
                        float d = (float) Math.hypot(e.getRawX() - cxS, e.getRawY() - cyS);
                        float raio = Math.max(20 * densidade, Math.min(250 * densidade, d + densidade));
                        lp.width = lp.height = (int) (raio * 2);
                        lp.leftMargin = (int) (cxS - raio);
                        lp.topMargin = (int) (cyS - raio);
                        v.setLayoutParams(lp);
                        return true;
                    }
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moveu = true;
                    if (moveu) {
                        lp.leftMargin = m0x + (int) dx;
                        lp.topMargin = m0y + (int) dy;
                        v.setLayoutParams(lp);
                        mostrarGuia(lp.leftMargin + lp.width / 2f, lp.topMargin + lp.height / 2f);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (redimensionando) {
                        redimensionando = false;
                        salvarPosicao(JOY, (int) cxS, (int) cyS, lp.width / 2);
                        redesenharBolhas();
                        return true;
                    }
                    esconderGuia();
                    if (moveu) {
                        int metade = lp.width / 2;
                        salvarPosicao(id, lp.leftMargin + metade, lp.topMargin + metade, metade);
                    } else {
                        long agora = System.currentTimeMillis();
                        if (id == ultimoId && agora - ultimoTempo < 400) {
                            ultimoId = NENHUM;
                            abrirBolha(id);
                        } else {
                            ultimoId = id;
                            ultimoTempo = agora;
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    redimensionando = false;
                    return true;
            }
            return false;
        }

        // Perto de uma das 4 alças (N, S, L, O) do anel do joystick
        private boolean pertoDaAlca(View v, MotionEvent e) {
            float c = v.getWidth() / 2f, r = v.getWidth() / 2f - densidade, alcance = densidade * 26;
            float[][] alcas = {{c, c - r}, {c, c + r}, {c - r, c}, {c + r, c}};
            for (float[] a : alcas) {
                if (Math.hypot(e.getX() - a[0], e.getY() - a[1]) <= alcance) return true;
            }
            return false;
        }
    }

    private void salvarPosicao(int id, int cx, int cy, int metadePx) {
        if (id == JOY) {
            prefs.edit().putString("joy", cx + "|" + cy + "|" + metadePx).apply();
        } else if (id == VISTA) {
            prefs.edit().putString("vista", cx + "|" + cy).apply();
        } else {
            MapeadorService.Config c = lerTecla(id);
            if (c == null) return;
            c.x = cx;
            c.y = cy;
            gravarTecla(id, c);
        }
    }

    private MapeadorService.Config lerTecla(int codigo) {
        return MapeadorService.Config.ler(prefs.getString(MapeadorService.PREFIXO + codigo, null));
    }

    private void gravarTecla(int codigo, MapeadorService.Config c) {
        prefs.edit().putString(MapeadorService.PREFIXO + codigo, c.texto()).apply();
    }

    // Lê "a|b|c" com n números; null se não existir ou estiver errado
    private static float[] lerNums(String s, int n) {
        if (s == null) return null;
        String[] p = s.split("\\|");
        if (p.length != n) return null;
        try {
            float[] r = new float[n];
            for (int i = 0; i < n; i++) r[i] = Float.parseFloat(p[i]);
            return r;
        } catch (NumberFormatException erro) {
            return null;
        }
    }

    // ---------- Perfis (1, 2 e 3) por jogo ----------

    // O que entra no perfil: teclas, joystick e vista (não entram as opções globais de tela)
    private static boolean ehChaveHud(String k) {
        return k.startsWith(MapeadorService.PREFIXO) || k.equals("joy") || k.startsWith("joy_") || k.startsWith("vista");
    }

    private String chaveSlot(int n) {
        return "perfil_" + pacote + "_" + n;
    }

    private void salvarPerfilAtivo() {
        salvarSlot(perfilAtivo);
    }

    // Toque no perfil: usa o perfil. Se estiver vazio, salva o HUD atual nele.
    private void selecionarSlot(int n) {
        if (n != perfilAtivo) guardarAtivo();
        if (prefs.getString(chaveSlot(n), null) == null) {
            // Perfil vazio: começa com o HUD em branco, sem copiar o que estava na tela
            aplicarDados("");
            perfilAtivo = n;
            prefs.edit().putInt("perfil_ativo_" + pacote, n).apply();
            redesenharBolhas();
            toast("Perfil " + n + " vazio. Monte o HUD e toque em Salvar.");
            atualizarPerfis();
        } else {
            carregarSlot(n);
        }
    }

    // Antes de trocar de perfil, guarda o que foi montado no perfil em uso (não perde a edição)
    private void guardarAtivo() {
        String atual = serializarHud();
        if (!atual.isEmpty() || prefs.getString(chaveSlot(perfilAtivo), null) != null) {
            prefs.edit().putString(chaveSlot(perfilAtivo), atual).apply();
        }
    }

    private String serializarHud() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!ehChaveHud(e.getKey())) continue;
            Object v = e.getValue();
            if (v instanceof Integer) sb.append(e.getKey()).append("=i:").append(v).append("\n");
            else if (v instanceof Boolean) sb.append(e.getKey()).append("=b:").append(v).append("\n");
            else sb.append(e.getKey()).append("=").append(v).append("\n");
        }
        return sb.toString();
    }

    private void salvarSlot(int n) {
        prefs.edit().putString(chaveSlot(n), serializarHud()).putInt("perfil_ativo_" + pacote, n).apply();
        perfilAtivo = n;
        toast("Perfil " + n + " salvo e em uso.");
        atualizarPerfis();
    }

    // ---------- Copiar, compartilhar e colar HUD ----------

    // Código do perfil: o HUD em uso (com as mudanças não salvas) se for o perfil ativo
    private String codigoDoPerfil(int n) {
        String dados = n == perfilAtivo ? serializarHud() : prefs.getString(chaveSlot(n), null);
        if (dados == null) return null;
        return CODIGO_HUD + android.util.Base64.encodeToString(
                dados.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
    }

    private void copiarHud(int n) {
        String codigo = codigoDoPerfil(n);
        if (codigo == null) {
            toast("Perfil " + n + " está vazio. Nada para copiar.");
            return;
        }
        ClipboardManager cb = (ClipboardManager) servico.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("HUD Perfil " + n, codigo));
        toast("Código do Perfil " + n + " copiado.");
    }

    private void compartilharHud(int n) {
        String codigo = codigoDoPerfil(n);
        if (codigo == null) {
            toast("Perfil " + n + " está vazio. Nada para compartilhar.");
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, codigo);
        Intent escolha = Intent.createChooser(i, "Compartilhar HUD");
        escolha.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        servico.startActivity(escolha);
    }

    private void abrirColar(int n) {
        perfilDestino = n;
        campoColar.setText("");
        caixaColar.setVisibility(View.VISIBLE);
        // A janela do menu só aceita teclado enquanto você cola; ao sair, volta a não pegar o foco do jogo
        menuPar.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        menuPar.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;
        atualizarMenu();
        campoColar.requestFocus();
        campoColar.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) servico.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(campoColar, InputMethodManager.SHOW_IMPLICIT);
        }, 250);
    }

    private void fecharColar() {
        if (caixaColar == null || caixaColar.getVisibility() != View.VISIBLE) return;
        InputMethodManager imm = (InputMethodManager) servico.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(campoColar.getWindowToken(), 0);
        campoColar.clearFocus();
        caixaColar.setVisibility(View.GONE);
        menuPar.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        menuPar.softInputMode = 0;
        atualizarMenu();
    }

    private void aplicarColar() {
        String s = campoColar.getText().toString().trim();
        if (!s.startsWith(CODIGO_HUD)) {
            toast("Código inválido. Ele começa com " + CODIGO_HUD);
            return;
        }
        String dados;
        try {
            dados = new String(android.util.Base64.decode(s.substring(CODIGO_HUD.length()), android.util.Base64.DEFAULT),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException erro) {
            toast("Código inválido.");
            return;
        }
        int n = perfilDestino;
        prefs.edit().putString(chaveSlot(n), dados).apply();
        if (n == perfilAtivo) {
            aplicarDados(dados);
            redesenharBolhas();
        }
        fecharColar();
        toast("HUD colado no Perfil " + n + ".");
        atualizarPerfis();
    }

    private TextView pilula(String s, Runnable acao) {
        TextView t = texto(s, 12, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = fundoTile();
        g.setColor(0xFF2A2A3A);
        t.setBackground(g);
        t.setPadding(dp(4), dp(9), dp(4), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), dp(2), dp(3), dp(6));
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> acao.run());
        efeitoToque(t);
        return t;
    }

    // ---------- Tecla que esconde o HUD ----------

    private String subEsconder() {
        int k = prefs.getInt("tecla_esconder", -1);
        return k < 0 ? "Selecionar tecla" : "Tecla: " + nomeTecla(k) + " (toque para trocar)";
    }

    private void capturarTeclaEsconder() {
        capturandoEsconder = true;
        alvoCaptura = null;
        trocandoDe = NENHUM;
        aguardandoTecla = true;
        abrirCartao(false);
        toast("Aperte a tecla que esconde e mostra o HUD.");
    }

    private void carregarSlot(int n) {
        String dados = prefs.getString(chaveSlot(n), null);
        if (dados == null) return;
        aplicarDados(dados);
        perfilAtivo = n;
        prefs.edit().putInt("perfil_ativo_" + pacote, n).apply();
        redesenharBolhas();
        toast("Perfil " + n + " em uso.");
        atualizarPerfis();
    }

    private void aplicarPerfil(int n) {
        String dados = prefs.getString(chaveSlot(n), null);
        if (dados != null) aplicarDados(dados);
    }

    private void aplicarDados(String dados) {
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : prefs.getAll().keySet()) {
            if (ehChaveHud(k)) ed.remove(k);
        }
        for (String linha : dados.split("\n")) {
            String[] p = linha.split("=", 2);
            if (p.length != 2) continue;
            if (p[1].startsWith("i:")) {
                try {
                    ed.putInt(p[0], Integer.parseInt(p[1].substring(2)));
                } catch (NumberFormatException erro) {
                    // valor inválido: ignora
                }
            } else if (p[1].startsWith("b:")) {
                ed.putBoolean(p[0], p[1].equals("b:true"));
            } else if (p[1].equals("true") || p[1].equals("false")) {
                ed.putBoolean(p[0], p[1].equals("true"));
            } else {
                ed.putString(p[0], p[1]);
            }
        }
        ed.apply();
    }

    private void atualizarPerfis() {
        for (int n = 1; n <= 3; n++) {
            if (perfilTiles[n - 1] == null) continue;
            TextView sub = (TextView) perfilTiles[n - 1].getChildAt(1);
            boolean salvo = prefs.getString(chaveSlot(n), null) != null;
            sub.setText((salvo ? "Salvo" : "Vazio") + (n == perfilAtivo ? " • em uso" : ""));
        }
    }

    // ---------- FPS ----------

    // Reinicia o contador para aplicar o novo tamanho
    private void reiniciarFps() {
        servico.stopService(new Intent(servico, FpsService.class));
        servico.startForegroundService(new Intent(servico, FpsService.class));
    }

    private void alternarFps() {
        boolean ligar = !prefs.getBoolean("fps_on", true);
        if (ligar && !Settings.canDrawOverlays(servico)) {
            toast("Ative 'Sobrepor a outros apps' para o contador aparecer.");
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + servico.getPackageName()));
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            servico.startActivity(i);
            return;
        }
        prefs.edit().putBoolean("fps_on", ligar).apply();
        FpsService.aplicar(servico);
        toast(ligar ? "Contador de FPS ligado. Se aparecer 'FPS --', ative o Shizuku." : "Contador de FPS desligado.");
        tela.postDelayed(this::atualizarTxtFps, 800);
    }
}
