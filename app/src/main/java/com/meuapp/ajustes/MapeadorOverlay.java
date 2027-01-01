package com.meuapp.ajustes;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

// Tudo que aparece por cima do jogo: botões, seta, ícone flutuante e menu de edição.
final class MapeadorOverlay {

    static final int[] CORES_SETA = {0xFFFFFFFF, 0xFFA855F7, 0xFF22D3EE, 0xFF4ADE80, 0xFFFBBF24, 0xFFFF4D6D};

    private final MapeadorService s;
    private final Context c;
    private final WindowManager wm;

    private FrameLayout camada;
    private Seta seta;
    private View captura;
    private TextView icone;
    private LinearLayout barra, painel, corpoPainel;
    private ScrollView rolagem;
    private TextView tituloPainel;
    private WindowManager.LayoutParams camadaPar, setaPar, capturaPar, iconePar, barraPar, painelPar;

    private boolean menuAberto = false, hudEscondido = false;
    private int barraX, barraY;              // onde o menu está (dá para arrastar)
    // cada botão vira uma janelinha só enquanto é editado: o resto da tela continua sendo do jogo
    private final Map<Object, FrameLayout> soltas = new HashMap<>();
    private boolean capturando = false;
    private String secao = null;             // "hud", "mouse", "ajustes" ou nenhuma (só a barra)
    private String subHud = "botoes";
    private Mapa.Botao selecionado;          // botão aberto no editor
    private Object ultimoToque;              // para reconhecer dois toques no mesmo botão
    private long ultimoToqueHora;
    private View botaoCancelar;              // aparece enquanto espera a tecla
    private int engolirSoltar;               // botão do mouse que acabou de ser escolhido
    private int perfilAberto, perfilApagar;  // linha aberta na lista de perfis
    private boolean maisTipos, aparencia;    // partes recolhidas do editor de botão
    private Grafico grafico;                 // linha do mouse e do dedo da vista, em tempo real
    private boolean colando = false, perdeuCaptura = false;
    private int tentativas;
    // vigia: se o Android soltar o mouse, o ponteiro do sistema assume (mais rápido). Pega de volta.
    private final Runnable vigia = new Runnable() {
        @Override
        public void run() {
            if (captura == null) return;
            garantirCaptura();
            captura.postDelayed(this, 250);
        }
    };
    private IntConsumer esperando;           // espera a próxima tecla
    private String esperandoTitulo;
    private float setaX, setaY;

    private static final int BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;

    MapeadorOverlay(MapeadorService servico) {
        s = servico;
        c = servico;
        wm = (WindowManager) servico.getSystemService(Context.WINDOW_SERVICE);
    }

    private int dp(float v) {
        return Estilo.dp(c, v);
    }

    private WindowManager.LayoutParams parametros(int w, int h, int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        // ocupa a tela toda, inclusive a área do furo/câmera: o toque cai onde o botão está desenhado
        if (Build.VERSION.SDK_INT >= 30) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.setFitInsetsTypes(0);
        } else if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return p;
    }

    void mostrar() {
        camada = new FrameLayout(c);
        camadaPar = parametros(-1, -1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(camada, camadaPar);

        captura = new View(c) {
            @Override
            public void onWindowFocusChanged(boolean foco) {
                super.onWindowFocusChanged(foco);
                if (foco) pedirCaptura();
                else capturando = false;
            }

            @Override
            public void onPointerCaptureChange(boolean tem) {
                super.onPointerCaptureChange(tem);
                capturando = tem;
                if (!tem && querCaptura()) {
                    if (s.mira()) {
                        perdeuCaptura = true;
                        if (grafico != null) grafico.soltas++;
                    }
                    post(MapeadorOverlay.this::garantirCaptura);
                }
            }
        };
        captura.setFocusable(true);
        captura.setFocusableInTouchMode(true);
        captura.setOnCapturedPointerListener((v, e) -> {
            mouse(e);
            return true;
        });
        capturaPar = parametros(1, 1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(captura, capturaPar);

        icone = Estilo.texto(c, "E", 18, Estilo.TEXTO, true);
        icone.setGravity(Gravity.CENTER);
        icone.setBackground(Estilo.degrade(c, 22));
        icone.setAlpha(0.6f);
        iconePar = parametros(dp(44), dp(44), BASE);
        iconePar.x = s.prefs.getInt("icone_x", dp(8));
        iconePar.y = s.prefs.getInt("icone_y", dp(90));
        final float[] ini = new float[4];
        final boolean[] andou = new boolean[1];
        icone.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                ini[0] = e.getRawX();
                ini[1] = e.getRawY();
                ini[2] = iconePar.x;
                ini[3] = iconePar.y;
                andou[0] = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - ini[0], dy = e.getRawY() - ini[1];
                if (Math.abs(dx) + Math.abs(dy) > dp(8)) andou[0] = true;
                if (andou[0]) {
                    iconePar.x = (int) (ini[2] + dx);
                    iconePar.y = (int) (ini[3] + dy);
                    atualizar(icone, iconePar);
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                if (andou[0]) {
                    s.prefs.edit().putInt("icone_x", iconePar.x).putInt("icone_y", iconePar.y).apply();
                } else {
                    abrirMenu(!menuAberto);
                }
            }
            return true;
        });
        wm.addView(icone, iconePar);
        icone.setVisibility(s.prefs.getBoolean("icone_visivel", true) ? View.VISIBLE : View.GONE);

        if (s.prefs.getBoolean("grafico_on", false)) ligarGrafico();

        seta = new Seta(c);
        setaPar = parametros(-1, -1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(seta, setaPar);

        android.graphics.Point t = s.tela();
        setaX = t.x / 2f;
        setaY = t.y / 2f;
        setaNaVista();
        reposicionar();
        atualizarCaptura();
        captura.postDelayed(vigia, 500);
        aviso("EduSense ligado · " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                android.view.KeyEvent.KEYCODE_GRAVE)) + " troca seta/mira");
    }

    void remover() {
        if (captura != null) captura.removeCallbacks(vigia);
        textoCalibracao(null);
        fecharJanelas();
        tirar(grafico);
        grafico = null;
        if (capturando && captura != null) captura.releasePointerCapture();
        capturando = false;
        for (View v : new View[]{captura, seta, icone, camada}) {
            if (v == null) continue;
            try {
                wm.removeView(v);
            } catch (IllegalArgumentException jaSaiu) {
                // o sistema já tinha removido
            }
        }
        captura = null;
    }

    private void atualizar(View v, WindowManager.LayoutParams p) {
        try {
            wm.updateViewLayout(v, p);
        } catch (IllegalArgumentException ignorado) {
        }
    }

    boolean editando() {
        return menuAberto;
    }

    // botões podem ser arrastados só na parte do teclado (HUD)
    private boolean arrastando() {
        return menuAberto;
    }

    // a seta reaparece em cima da vista
    private void setaNaVista() {
        if (!s.mapa.vistaLigada) return;
        android.graphics.Point t = s.tela();
        setaX = s.mapa.vistaX * t.x + MapeadorService.origemX;
        setaY = s.mapa.vistaY * t.y + MapeadorService.origemY;
    }

    boolean hudEscondido() {
        return hudEscondido;
    }

    boolean esperandoTecla() {
        return esperando != null;
    }

    void teclaEscolhida(int k) {
        IntConsumer x = esperando;
        esperando = null;
        if (x == null) return;
        x.accept(k);
        s.salvar();
        desenhar();
        preencher();
    }

    void cancelarEscolha() {
        esperando = null;
        preencher();
    }

    // a seta está em cima desta peça do menu?
    private boolean setaSobre(View v) {
        if (v == null || !v.isAttachedToWindow()) return false;
        int[] p = new int[2];
        v.getLocationOnScreen(p);
        return setaX >= p[0] && setaX <= p[0] + v.getWidth() && setaY >= p[1] && setaY <= p[1] + v.getHeight();
    }

    void alternarIcone() {
        boolean v = icone.getVisibility() != View.VISIBLE;
        icone.setVisibility(v ? View.VISIBLE : View.GONE);
        s.prefs.edit().putBoolean("icone_visivel", v).apply();
        if (!v) abrirMenu(false);
    }

    void alternarHud() {
        hudEscondido = !hudEscondido;
        camada.setVisibility(hudEscondido ? View.INVISIBLE : View.VISIBLE);
        atualizarCaptura();
    }

    void modoMira(boolean on) {
        setaNaVista();
        seta.invalidate();
        garantirCaptura();
        aviso(on ? "Modo mira" : "Modo seta");
    }

    void reposicionar() {
        // a tela girou: o menu fecha e a seta volta para dentro da tela
        camada.post(() -> {
            if (menuAberto && camada.getWidth() > 0) abrirMenu(false);
            android.graphics.Point t = s.tela();
            setaX = Math.min(setaX, t.x - 1);
            setaY = Math.min(setaY, t.y - 1);
            int[] onde = new int[2];
            camada.getLocationOnScreen(onde);
            MapeadorService.origemX = onde[0];
            MapeadorService.origemY = onde[1];
            desenhar();
        });
    }

    void avisar(String t) {
        aviso(t);
    }

    // faixa com o relógio da calibração: aparece no vídeo e casa com o relatório
    private TextView faixaCal;

    void textoCalibracao(String t) {
        if (t == null) {
            tirar(faixaCal);
            faixaCal = null;
            return;
        }
        if (faixaCal == null) {
            faixaCal = Estilo.texto(c, t, 15, 0xFFFFFFFF, true);
            faixaCal.setBackgroundColor(0xFF000000);
            faixaCal.setGravity(Gravity.CENTER);
            WindowManager.LayoutParams p = parametros(dp(330), dp(26),
                    BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            p.x = (s.tela().x - dp(330)) / 2;
            p.y = 0;
            wm.addView(faixaCal, p);
        }
        faixaCal.setText(t);
    }

    private void aviso(String t) {
        Toast.makeText(c, t, Toast.LENGTH_SHORT).show();
    }

    // ---------- mouse ----------
    private void pedirCaptura() {
        if (captura == null || capturando || !querCaptura() || !captura.hasWindowFocus()) return;
        captura.requestFocus();
        captura.requestPointerCapture();
        if (Build.VERSION.SDK_INT >= 30) captura.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_TRACKBALL);
        capturando = true;
    }

    private void garantirCaptura() {
        if (captura == null || colando || !querCaptura()) return;
        capturando = captura.hasPointerCapture();
        if (capturando) {
            tentativas = 0;
            if (perdeuCaptura) {
                perdeuCaptura = false;
                aviso("Mouse recapturado");
            }
            return;
        }
        if (captura.hasWindowFocus()) {
            pedirCaptura();
        } else if (++tentativas % 4 == 0) {
            // outra janela ficou com o foco: recoloca a nossa
            capturaPar.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            atualizar(captura, capturaPar);
            atualizarCaptura();
        }
    }

    private boolean querCaptura() {
        return !hudEscondido && s.prefs.getBoolean("mouse_ligado", true);
    }

    // HUD escondido ou mouse desligado: volta o ponteiro normal do Android
    private void atualizarCaptura() {
        if (captura == null) return;
        if (querCaptura()) {
            capturaPar.flags = BASE & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
            atualizar(captura, capturaPar);
            captura.post(this::pedirCaptura);
        } else {
            if (capturando) captura.releasePointerCapture();
            capturando = false;
            capturaPar.flags = BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            atualizar(captura, capturaPar);
        }
        seta.invalidate();
    }

    private void mouse(MotionEvent e) {
        int acao = e.getActionMasked();
        if (acao == MotionEvent.ACTION_BUTTON_PRESS || acao == MotionEvent.ACTION_BUTTON_RELEASE) {
            int b = e.getActionButton();
            int cod = b == MotionEvent.BUTTON_PRIMARY ? Mapa.MOUSE_E
                    : b == MotionEvent.BUTTON_SECONDARY ? Mapa.MOUSE_D
                    : b == MotionEvent.BUTTON_TERTIARY ? Mapa.MOUSE_MEIO
                    : b == MotionEvent.BUTTON_BACK ? Mapa.MOUSE_4
                    : b == MotionEvent.BUTTON_FORWARD ? Mapa.MOUSE_5 : 0;
            if (cod != 0) botaoMouse(cod, acao == MotionEvent.ACTION_BUTTON_PRESS);
            return;
        }
        if (acao == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v == 0) return;
            if (menuAberto && esperando != null) {
                teclaEscolhida(v > 0 ? Mapa.RODA_CIMA : Mapa.RODA_BAIXO);
            } else if (!s.mira()) {
                if (menuAberto) {
                    if (rolagem != null) rolagem.smoothScrollBy(0, v > 0 ? -dp(70) : dp(70));
                    return;
                }
                s.rolarSeta(setaX - MapeadorService.origemX, setaY - MapeadorService.origemY, v > 0);
            } else {
                int cod = v > 0 ? Mapa.RODA_CIMA : Mapa.RODA_BAIXO;
                s.entrada(cod, true, false);
                s.entrada(cod, false, false);
            }
            return;
        }
        // soma também os movimentos agrupados pelo Android (sem isso a mira "perde" movimento)
        float dx = 0, dy = 0;
        for (int i = 0; i < e.getHistorySize(); i++) {
            dx += e.getHistoricalX(i);
            dy += e.getHistoricalY(i);
        }
        dx += e.getX();
        dy += e.getY();
        if (dx == 0 && dy == 0) return;
        if (s.mira()) {
            s.mouseMovido(dx, dy);
        } else {
            float k = s.prefs.getInt("seta_vel", 130) / 100f;
            android.graphics.Point t = s.tela();
            setaX = Math.max(0, Math.min(t.x - 1, setaX + dx * k));
            setaY = Math.max(0, Math.min(t.y - 1, setaY + dy * k));
            seta.invalidate();
            s.arrastarSeta(setaX - MapeadorService.origemX, setaY - MapeadorService.origemY);
        }
    }

    private void botaoMouse(int cod, boolean baixo) {
        if (!baixo && cod == engolirSoltar) {
            engolirSoltar = 0;
            return;
        }
        // escolhendo tecla: qualquer botão vale (o esquerdo em cima de "Cancelar" só clica)
        if (menuAberto && esperando != null && !(cod == Mapa.MOUSE_E && setaSobre(botaoCancelar))) {
            if (baixo) {
                engolirSoltar = cod;
                teclaEscolhida(cod);
            }
            return;
        }
        boolean troca = cod == s.prefs.getInt("tecla_suspender", android.view.KeyEvent.KEYCODE_GRAVE);
        if (!menuAberto && (s.mira() || troca)) {
            s.entrada(cod, baixo, false);
        } else if (cod == Mapa.MOUSE_E) {
            float x = setaX - MapeadorService.origemX, y = setaY - MapeadorService.origemY;
            if (s.motorTurbo()) s.cliqueSeta(baixo, x, y);
            else s.cliqueSetaBasico(baixo, x, y);
        }
    }

    // ---------- seta ----------
    private final class Seta extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap skin;

        Seta(Context ctx) {
            super(ctx);
            File f = new File(ctx.getFilesDir(), "seta_skin.png");
            if (s.prefs.getBoolean("seta_skin_ativa", false) && f.exists()) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 256);
                o.inJustDecodeBounds = false;
                skin = BitmapFactory.decodeFile(f.getPath(), o);
            }
        }

        void semSkin() {
            skin = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (s.mira() || !querCaptura()) return;
            float x = setaX - MapeadorService.origemX, y = setaY - MapeadorService.origemY;
            float t = dp(s.prefs.getInt("seta_tam", 22));
            if (skin != null) {
                canvas.drawBitmap(skin, null, new RectF(x, y, x + t * 1.4f, y + t * 1.4f), p);
                return;
            }
            Path a = new Path();
            a.moveTo(x, y);
            a.lineTo(x, y + t);
            a.lineTo(x + t * 0.27f, y + t * 0.75f);
            a.lineTo(x + t * 0.45f, y + t * 1.12f);
            a.lineTo(x + t * 0.62f, y + t * 1.04f);
            a.lineTo(x + t * 0.45f, y + t * 0.68f);
            a.lineTo(x + t * 0.8f, y + t * 0.68f);
            a.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(CORES_SETA[s.prefs.getInt("seta_cor", 0) % CORES_SETA.length]);
            canvas.drawPath(a, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.5f));
            p.setColor(0xFF000000);
            canvas.drawPath(a, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    // ---------- gráfico de diagnóstico ----------
    private void ligarGrafico() {
        grafico = new Grafico(c);
        wm.addView(grafico, parametros(-1, -1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE));
    }

    private void alternarGrafico() {
        boolean ligar = grafico == null;
        s.prefs.edit().putBoolean("grafico_on", ligar).apply();
        if (ligar) {
            ligarGrafico();
            menuNaFrente();
            aviso("Gráfico ligado: toque em Jogar e gire a câmera");
        } else {
            tirar(grafico);
            grafico = null;
        }
        pintarBarra();
    }

    void graficoMouse(float mx, float my) {
        if (grafico != null) grafico.pedido += (float) Math.hypot(mx, my);
    }

    void graficoDedo(int id, float x, float y) {
        if (grafico != null) grafico.dedo(id, x, y);
    }

    // Amarelo = o que o mouse pediu. Ciano = o quanto o dedo andou de verdade.
    // Na tela: o caminho do dedo, ponto verde quando ele encosta e vermelho quando levanta.
    private final class Grafico extends View {
        private static final int N = 200, PONTOS = 400, MARCAS = 24;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] mouse = new float[N], andou = new float[N];
        private final float[] px = new float[PONTOS], py = new float[PONTOS];
        private final int[] pid = new int[PONTOS];
        private final long[] phora = new long[PONTOS];
        private final float[] ex = new float[MARCAS], ey = new float[MARCAS];
        private final boolean[] encostou = new boolean[MARCAS];
        private final long[] ehora = new long[MARCAS];
        private int i, ip, ie, ultimoId;
        private float ultimoX, ultimoY, pedido, feito;
        int trocas, soltas;

        private final Runnable amostra = new Runnable() {
            @Override
            public void run() {
                if (!isAttachedToWindow()) return;
                mouse[i] = pedido;
                andou[i] = feito;
                pedido = feito = 0;
                i = (i + 1) % N;
                invalidate();
                postDelayed(this, 20);
            }
        };

        Grafico(Context ctx) {
            super(ctx);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            removeCallbacks(amostra);
            post(amostra);
        }

        private void marca(float x, float y, boolean desceu) {
            ex[ie] = x;
            ey[ie] = y;
            encostou[ie] = desceu;
            ehora[ie] = android.os.SystemClock.uptimeMillis();
            ie = (ie + 1) % MARCAS;
        }

        void dedo(int id, float x, float y) {
            if (id != ultimoId) {
                if (ultimoId != 0) marca(ultimoX, ultimoY, false);
                if (id != 0) {
                    marca(x, y, true);
                    trocas++;
                }
            } else if (id != 0) {
                if (x == ultimoX && y == ultimoY) return;
                feito += (float) Math.hypot(x - ultimoX, y - ultimoY);
            } else {
                return;
            }
            if (id != 0) {
                px[ip] = x;
                py[ip] = y;
                pid[ip] = id;
                phora[ip] = android.os.SystemClock.uptimeMillis();
                ip = (ip + 1) % PONTOS;
            }
            ultimoId = id;
            ultimoX = x;
            ultimoY = y;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            long agora = android.os.SystemClock.uptimeMillis();
            float ox = MapeadorService.origemX, oy = MapeadorService.origemY;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.5f));
            // caminho do dedo (últimos 1,5 s)
            p.setColor(0xFF22D3EE);
            for (int k = 1; k < PONTOS; k++) {
                int a = (ip + k - 1) % PONTOS, b = (ip + k) % PONTOS;
                if (pid[a] == 0 || pid[a] != pid[b] || agora - phora[a] > 1500) continue;
                canvas.drawLine(px[a] - ox, py[a] - oy, px[b] - ox, py[b] - oy, p);
            }
            p.setStyle(Paint.Style.FILL);
            for (int k = 0; k < MARCAS; k++) {
                if (ehora[k] == 0 || agora - ehora[k] > 1500) continue;
                p.setColor(encostou[k] ? 0xFF4ADE80 : 0xFFFF4D6D);
                canvas.drawCircle(ex[k] - ox, ey[k] - oy, dp(encostou[k] ? 5 : 7), p);
            }

            // painel: velocidade ao longo do tempo (4 segundos)
            float w = Math.min(dp(360), getWidth() * 0.5f), h = dp(78);
            float x0 = (getWidth() - w) / 2, y0 = getHeight() - h - dp(62);
            p.setColor(0xB0000000);
            canvas.drawRect(x0, y0, x0 + w, y0 + h, p);
            float topo = 30;
            for (int k = 0; k < N; k++) topo = Math.max(topo, Math.max(mouse[k], andou[k]));
            p.setStyle(Paint.Style.STROKE);
            for (int serie = 0; serie < 2; serie++) {
                float[] v = serie == 0 ? mouse : andou;
                p.setColor(serie == 0 ? 0xFFFBBF24 : 0xFF22D3EE);
                p.setStrokeWidth(dp(serie == 0 ? 2.5f : 1.2f));
                for (int k = 1; k < N; k++) {
                    float a = v[(i + k - 1) % N], b = v[(i + k) % N];
                    canvas.drawLine(x0 + w * (k - 1) / N, y0 + h - dp(4) - (h - dp(22)) * a / topo,
                            x0 + w * k / N, y0 + h - dp(4) - (h - dp(22)) * b / topo, p);
                }
            }
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(dp(10));
            p.setTextAlign(Paint.Align.LEFT);
            p.setColor(0xFFFBBF24);
            canvas.drawText("mouse", x0 + dp(6), y0 + dp(12), p);
            p.setColor(0xFF22D3EE);
            canvas.drawText("dedo", x0 + dp(48), y0 + dp(12), p);
            p.setColor(0xFFFFFFFF);
            canvas.drawText("trocas: " + trocas + "   mouse solto: " + soltas, x0 + dp(86), y0 + dp(12), p);
            if (s.mira() && !capturando) {
                p.setColor(0xFFFF4D6D);
                p.setTextSize(dp(14));
                canvas.drawText("MOUSE SOLTO!", x0 + dp(6), y0 - dp(8), p);
            }
        }
    }

    // ---------- botões desenhados sobre o jogo ----------
    private void desenhar() {
        camada.removeAllViews();
        int w = camada.getWidth(), h = camada.getHeight();
        if (w == 0 || h == 0) return;
        Mapa m = s.mapa;
        Set<Object> usadas = new HashSet<>();
        boolean nova = false;
        if (m.joyLigado) {
            nova |= posicionar("joy", usadas, new Analogico(), m.joyX, m.joyY,
                    dp(Math.max(m.joyRaio, arrastando() ? m.joyRaio + m.joyExtra : 0)) * 2 + dp(16), m.alfaGeral,
                    (x, y) -> {
                        m.joyX = x;
                        m.joyY = y;
                    }, () -> doisToques("joy", null, "andar"),
                    m.joyRaio + "," + m.joyExtra + "," + java.util.Arrays.toString(m.joyTeclas));
        }
        if (m.vistaLigada) {
            nova |= posicionar("vista", usadas, bolha("VISTA", false), m.vistaX, m.vistaY, dp(58), m.alfaGeral, (x, y) -> {
                m.vistaX = x;
                m.vistaY = y;
            }, () -> doisToques("vista", null, "vista"), "");
        }
        for (Mapa.Botao b : m.botoes) {
            String t = b.nome.isEmpty() ? Mapa.nomeTecla(b.tecla) : b.nome;
            nova |= posicionar(b, usadas, bolha(t, b == selecionado), b.x, b.y, dp(b.tamanho), b.alfa, (x, y) -> {
                b.x = x;
                b.y = y;
            }, () -> doisToques(b, b, "editar"), t + (b == selecionado));
        }
        // tira as janelinhas que não existem mais
        for (Object k : new HashSet<>(soltas.keySet())) {
            if (!usadas.contains(k)) tirar(soltas.remove(k));
        }
        if (nova) menuNaFrente();
    }

    // Analógico: círculo, cruz no centro e uma bolinha em cada ponta (tudo anda junto)
    private final class Analogico extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Analogico() {
            super(MapeadorOverlay.this.c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            Mapa m = s.mapa;
            float meio = getWidth() / 2f, r = dp(m.joyRaio);
            // círculo pontilhado: até onde o toque vai
            if (arrastando() && m.joyExtra != 0) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(Estilo.CIANO);
                float alcance = Math.max(dp(10), dp(m.joyRaio + m.joyExtra));
                for (int i = 0; i < 36; i += 2) {
                    double a1 = Math.PI * i / 18, a2 = Math.PI * (i + 1) / 18;
                    canvas.drawLine(meio + (float) Math.cos(a1) * alcance, meio + (float) Math.sin(a1) * alcance,
                            meio + (float) Math.cos(a2) * alcance, meio + (float) Math.sin(a2) * alcance, p);
                }
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x55000000);
            canvas.drawCircle(meio, meio, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(Estilo.ROXO);
            canvas.drawCircle(meio, meio, r, p);
            p.setStrokeWidth(dp(1));
            p.setColor(0xFFFFFFFF);
            canvas.drawLine(meio - r, meio, meio + r, meio, p);
            canvas.drawLine(meio, meio - r, meio, meio + r, p);
            canvas.drawCircle(meio, meio, dp(9), p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Estilo.CIANO);
            canvas.drawCircle(meio, meio, dp(2), p);
            float[][] pontas = {{0, -1}, {-1, 0}, {0, 1}, {1, 0}};
            p.setTextSize(dp(11));
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 4; i++) {
                float px = meio + pontas[i][0] * r, py = meio + pontas[i][1] * r;
                p.setColor(Estilo.ROXO);
                canvas.drawCircle(px, py, dp(6), p);
                p.setColor(0xFFFFFFFF);
                canvas.drawText(Mapa.nomeTecla(m.joyTeclas[i]),
                        meio + pontas[i][0] * (r - dp(18)), meio + pontas[i][1] * (r - dp(18)) + dp(4), p);
            }
        }
    }

    private TextView bolha(String rotulo, boolean marcada) {
        TextView v = Estilo.texto(c, rotulo, rotulo.length() > 3 ? 10 : 14, Estilo.TEXTO, true);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(marcada ? 0xCC7C3AED : 0x88000000);
        g.setStroke(dp(2), marcada ? 0xFFFFFFFF : Estilo.ROXO);
        v.setBackground(g);
        return v;
    }

    private interface Posicao {
        void nova(float x, float y);
    }

    // Devolve true quando precisou criar uma janela nova
    private boolean posicionar(Object chave, Set<Object> usadas, View v, float fx, float fy, int tam, int alfa,
                               Posicao mover, Runnable tocar, String marca) {
        int x = Math.round(fx * camada.getWidth() - tam / 2f), y = Math.round(fy * camada.getHeight() - tam / 2f);
        if (!arrastando()) {
            v.setAlpha(alfa / 100f);
            camada.addView(v, new FrameLayout.LayoutParams(tam, tam));
            v.setX(x);
            v.setY(y);
            return false;
        }
        usadas.add(chave);
        FrameLayout janela = soltas.get(chave);
        boolean nova = janela == null;
        // nada mudou nesta janelinha: não mexe nela (cada atualização custa e travava o menu)
        String agora = System.identityHashCode(s.mapa) + "|" + x + "|" + y + "|" + tam + "|" + alfa + "|" + marca;
        if (!nova && agora.equals(janela.getTag())) return false;
        if (nova) janela = new FrameLayout(c);
        janela.setTag(agora);
        janela.removeAllViews();
        v.setAlpha(Math.max(12, alfa) / 100f);   // no menu nunca some de todo
        janela.addView(v, new FrameLayout.LayoutParams(tam, tam));
        final WindowManager.LayoutParams p = parametros(tam, tam, BASE);
        p.x = x;
        p.y = y;
        final FrameLayout alvo = janela;
        final float[] ini = new float[4];
        final boolean[] andou = new boolean[1];
        janela.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                ini[0] = e.getRawX();
                ini[1] = e.getRawY();
                ini[2] = p.x;
                ini[3] = p.y;
                andou[0] = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - ini[0], dy = e.getRawY() - ini[1];
                if (Math.abs(dx) + Math.abs(dy) > dp(5)) andou[0] = true;
                if (andou[0]) {
                    alvo.setTag(null);   // arrastada: o próximo desenho confere a posição
                    p.x = Math.round(ini[2] + dx);
                    p.y = Math.round(ini[3] + dy);
                    atualizar(alvo, p);
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                if (andou[0]) {
                    mover.nova(limite((p.x + tam / 2f) / camada.getWidth()),
                            limite((p.y + tam / 2f) / camada.getHeight()));
                    s.salvar();
                } else {
                    camada.post(tocar);
                }
            }
            return true;
        });
        if (nova) {
            soltas.put(chave, janela);
            wm.addView(janela, p);
        } else {
            atualizar(janela, p);
        }
        return nova;
    }

    private float limite(float v) {
        return Math.max(0.01f, Math.min(0.99f, v));
    }

    // ---------- menu: barra com ícones e um painel largo ----------
    private void abrirMenu(boolean abrir) {
        if (abrir == menuAberto) return;
        s.definirMira(false);
        s.soltarTudo();
        menuAberto = abrir;
        secao = null;
        selecionado = null;
        esperando = null;
        desenhar();
        if (abrir) {
            criarBarra();
        } else {
            s.salvar();
            fecharJanelas();
        }
        atualizarCaptura();
    }

    private void tirar(View v) {
        if (v == null) return;
        try {
            wm.removeView(v);
        } catch (IllegalArgumentException ignorado) {
        }
    }

    private void fecharJanelas() {
        for (FrameLayout j : soltas.values()) tirar(j);
        soltas.clear();
        tirar(barra);
        tirar(painel);
        barra = null;
        painel = null;
        rolagem = null;
    }

    // a seta precisa ficar por cima do menu
    private void setaNaFrente() {
        tirar(seta);
        wm.addView(seta, setaPar);
    }

    // janelinhas novas nascem por cima: traz o menu e a seta de volta para a frente
    private void menuNaFrente() {
        if (barra == null) return;
        tirar(barra);
        wm.addView(barra, barraPar);
        if (painel != null && painel.getParent() != null) {
            tirar(painel);
            wm.addView(painel, painelPar);
        }
        setaNaFrente();
    }

    // Arrastar a barra ou o título do painel move o menu inteiro
    private void arrastavel(View v) {
        final float[] ini = new float[4];
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                ini[0] = e.getRawX();
                ini[1] = e.getRawY();
                ini[2] = barraX;
                ini[3] = barraY;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                barraX = Math.round(ini[2] + e.getRawX() - ini[0]);
                barraY = Math.round(ini[3] + e.getRawY() - ini[1]);
                posicionarMenu();
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                s.prefs.edit().putInt("menu_x", barraX).putInt("menu_y", barraY).apply();
            }
            return true;
        });
    }

    private void posicionarMenu() {
        android.graphics.Point t = s.tela();
        barraX = Math.max(0, Math.min(t.x - barraPar.width, barraX));
        barraY = Math.max(0, Math.min(t.y - barraPar.height, barraY));
        barraPar.x = barraX;
        barraPar.y = barraY;
        atualizar(barra, barraPar);
        if (painel == null) return;
        // o painel fica embaixo da barra; se não couber, vai para cima dela
        int y = barraY + barraPar.height + dp(4);
        if (y + painelPar.height > t.y) y = barraY - painelPar.height - dp(4);
        painelPar.y = Math.max(0, y);
        painelPar.x = Math.max(0, Math.min(t.x - painelPar.width, barraX + (barraPar.width - painelPar.width) / 2));
        atualizar(painel, painelPar);
    }

    private void criarBarra() {
        tirar(barra);
        barra = new LinearLayout(c);
        barra.setPadding(dp(10), dp(6), dp(10), dp(6));
        barra.setBackground(Estilo.fundo(c, 0xF20C0912, 30, Estilo.ROXO));
        arrastavel(barra);
        pintarBarra();
        barraPar = parametros(dp(20 + 44 + 5 * 72 + 8 + 100), dp(66), BASE);
        android.graphics.Point t = s.tela();
        barraPar.width = Math.min(barraPar.width, t.x - dp(8));
        barraX = Math.max(0, Math.min(t.x - barraPar.width,
                s.prefs.getInt("menu_x", (t.x - barraPar.width) / 2)));
        barraY = Math.max(0, Math.min(t.y - barraPar.height, s.prefs.getInt("menu_y", dp(6))));
        barraPar.x = barraX;
        barraPar.y = barraY;
        wm.addView(barra, barraPar);
        setaNaFrente();
    }

    // troca só o que está dentro da barra: a janela continua a mesma, sem piscar
    private void pintarBarra() {
        if (barra == null) return;
        barra.removeAllViews();
        TextView alca = Estilo.texto(c, "✥", 24, Estilo.LILAS, true);
        alca.setGravity(Gravity.CENTER);
        arrastavel(alca);
        barra.addView(alca, new LinearLayout.LayoutParams(dp(44), -1));
        icone("mapeador", "Teclas", "hud".equals(secao), () -> escolher("hud"));
        icone("mouse", "Mouse", "mouse".equals(secao), () -> escolher("mouse"));
        icone("ajustes", "Ajustes", "ajustes".equals(secao), () -> escolher("ajustes"));
        icone("grafico", "Gráfico", grafico != null, this::alternarGrafico);
        icone("casa", "Início", false, this::irParaOApp);
        TextView ok = Estilo.botao(c, "✓ Jogar", true, () -> abrirMenu(false));
        ok.setTextSize(13);
        ok.setSingleLine(true);
        ok.setPadding(dp(4), dp(11), dp(4), dp(11));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(100), -2);
        p.gravity = Gravity.CENTER_VERTICAL;
        p.setMargins(dp(8), 0, 0, 0);
        barra.addView(ok, p);
    }

    private void icone(String desenho, String nome, boolean marcado, Runnable acao) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        if (marcado) b.setBackground(Estilo.degrade(c, 22));
        LinearLayout.LayoutParams pi = new LinearLayout.LayoutParams(dp(28), dp(28));
        pi.gravity = Gravity.CENTER_HORIZONTAL;
        b.addView(new Estilo.Icone(c, desenho), pi);
        TextView rotulo = Estilo.texto(c, nome, 11, Estilo.TEXTO, true);
        rotulo.setGravity(Gravity.CENTER);
        b.addView(rotulo, new LinearLayout.LayoutParams(-1, -2));
        b.setOnClickListener(v -> acao.run());
        barra.addView(b, new LinearLayout.LayoutParams(dp(72), -1));
    }

    private void irParaOApp() {
        abrirMenu(false);
        android.content.Intent i = new android.content.Intent(c, MainActivity.class);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("inicio", true);
        c.startActivity(i);
        s.fecharOverlay();
    }

    private void escolher(String nova) {
        // tocar no mesmo ícone fecha o painel
        secao = nova.equals(secao) ? null : nova;
        selecionado = null;
        esperando = null;
        perfilAberto = perfilApagar = 0;
        if ("editar".equals(subHud)) subHud = "botoes";
        desenhar();
        pintarBarra();
        if (secao == null) {
            tirar(painel);
            painel = null;
            rolagem = null;
        } else if (painel == null) {
            criarPainel();
        } else {
            preencher();
            rolagem.post(() -> {
                if (rolagem != null) rolagem.scrollTo(0, 0);
            });
        }
    }

    // um toque marca o botão; dois toques abrem os ajustes dele
    private void doisToques(Object chave, Mapa.Botao b, String sub) {
        long agora = android.os.SystemClock.uptimeMillis();
        boolean duplo = chave.equals(ultimoToque) && agora - ultimoToqueHora < 450;
        ultimoToque = duplo ? null : chave;
        ultimoToqueHora = agora;
        if (esperando != null) return;
        if (b != null) selecionado = b;
        if (duplo) {
            abrirHud(sub);
        } else {
            desenhar();
            if ("editar".equals(subHud)) preencher();
        }
    }

    private void abrirHud(String sub) {
        subHud = sub;
        esperando = null;
        secao = "hud";
        desenhar();
        pintarBarra();
        if (painel == null) criarPainel();
        else preencher();
    }

    private void criarPainel() {
        painel = new LinearLayout(c);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setPadding(dp(12), dp(6), dp(12), dp(8));
        painel.setBackground(Estilo.fundo(c, 0xF20C0912, 20, Estilo.ROXO));

        LinearLayout topo = new LinearLayout(c);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        tituloPainel = Estilo.texto(c, "", 13, Estilo.LILAS, true);
        topo.addView(tituloPainel, new LinearLayout.LayoutParams(0, -2, 1f));
        topo.addView(Estilo.texto(c, "✥ arraste aqui", 10, Estilo.SUB, false));
        topo.setPadding(dp(2), dp(3), dp(2), dp(5));
        arrastavel(topo);
        painel.addView(topo);

        rolagem = new ScrollView(c);
        corpoPainel = new LinearLayout(c);
        corpoPainel.setOrientation(LinearLayout.VERTICAL);
        rolagem.addView(corpoPainel);
        painel.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1f));

        android.graphics.Point t = s.tela();
        boolean deitado = t.x > t.y;
        painelPar = parametros(deitado ? Math.min(dp(600), t.x * 3 / 4) : t.x - dp(16),
                deitado ? Math.min(dp(240), t.y * 3 / 5) : t.y / 2, BASE);
        preencher();
        wm.addView(painel, painelPar);
        posicionarMenu();
        setaNaFrente();
    }

    // Troca só o conteúdo do painel (a janela continua a mesma)
    private void preencher() {
        if (painel == null) return;
        int y = rolagem.getScrollY();
        corpoPainel.removeAllViews();
        if (esperando != null) {
            tituloPainel.setText(esperandoTitulo);
            paginaEsperar(corpoPainel);
        } else if ("mouse".equals(secao)) {
            tituloPainel.setText("Mouse e seta");
            paginaMouse(corpoPainel);
        } else if ("ajustes".equals(secao)) {
            tituloPainel.setText("Ajustes");
            paginaAjustes(corpoPainel);
        } else {
            tituloPainel.setText("Teclas do jogo (HUD)");
            paginaHud(corpoPainel);
        }
        rolagem.post(() -> {
            if (rolagem != null) rolagem.scrollTo(0, y);
        });
    }

    // ---------- peças ----------
    private void linha(LinearLayout pai, View... vs) {
        LinearLayout l = new LinearLayout(c);
        for (View v : vs) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
            p.setMargins(dp(2), dp(2), dp(2), dp(2));
            l.addView(v, p);
        }
        pai.addView(l, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView botao(String t, boolean marcado, Runnable acao) {
        TextView b = Estilo.botao(c, t, marcado, acao);
        b.setTextSize(11);
        b.setPadding(dp(6), dp(7), dp(6), dp(7));
        return b;
    }

    private void nota(LinearLayout l, String t) {
        TextView v = Estilo.texto(c, t, 10, Estilo.SUB, false);
        v.setPadding(dp(3), dp(3), dp(3), dp(2));
        l.addView(v);
    }

    // Botão de ajuste: um toque anda um passo; segurando, repete cada vez mais rápido
    private TextView repetidor(String rotulo, Runnable acao) {
        TextView t = botao(rotulo, false, null);
        final int[] vezes = new int[1];
        final Runnable repete = new Runnable() {
            @Override
            public void run() {
                if (!t.isAttachedToWindow()) return;
                vezes[0]++;
                acao.run();
                t.postDelayed(this, vezes[0] > 12 ? 35 : 90);
            }
        };
        t.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                vezes[0] = 0;
                t.setAlpha(0.6f);
                t.postDelayed(repete, 350);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                t.removeCallbacks(repete);
                t.setAlpha(1f);
                if (a == MotionEvent.ACTION_UP && vezes[0] == 0) acao.run();
            }
            return true;
        });
        return t;
    }

    private interface Ler {
        int valor();
    }

    // "nome   −10  −1  valor  +1  +10"
    private void passo(LinearLayout l, String nome, Ler ler, IntConsumer gravar,
                       int min, int max, int de, int grande, String unidade) {
        LinearLayout linha = new LinearLayout(c);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        linha.addView(Estilo.texto(c, nome, 11, Estilo.TEXTO, false), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView v = Estilo.texto(c, ler.valor() + unidade, 12, Estilo.LILAS, true);
        v.setGravity(Gravity.CENTER);
        IntConsumer mudar = d -> {
            gravar.accept(Math.max(min, Math.min(max, ler.valor() + d)));
            v.setText(ler.valor() + unidade);
            s.salvar();
            desenhar();
        };
        int[] antes = grande > 0 ? new int[]{-grande, -de} : new int[]{-de};
        for (int d : antes) linha.addView(repetidor("−" + (grande > 0 ? -d : ""), () -> mudar.accept(d)), mini());
        linha.addView(v, new LinearLayout.LayoutParams(dp(54), -2));
        int[] depois = grande > 0 ? new int[]{de, grande} : new int[]{de};
        for (int d : depois) linha.addView(repetidor("+" + (grande > 0 ? d : ""), () -> mudar.accept(d)), mini());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        l.addView(linha, p);
    }

    private LinearLayout.LayoutParams mini() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(42), -2);
        p.setMargins(dp(2), 0, dp(2), 0);
        return p;
    }

    private TextView chave(String nome, boolean ligado, Runnable trocar) {
        return botao(nome + (ligado ? ":  LIGADO" : ":  desligado"), ligado, () -> {
            trocar.run();
            s.salvar();
            desenhar();
            preencher();
        });
    }

    private interface Mover {
        void passo(int dx, int dy);
    }

    // setas para acertar a posição de 2 em 2 pixels
    private void ajusteFino(LinearLayout l, Mover m) {
        nota(l, "Ajuste fino da posição (cada toque anda 2 pixels):");
        int[][] d = {{-2, 0}, {0, -2}, {0, 2}, {2, 0}};
        String[] n = {"←", "↑", "↓", "→"};
        View[] bs = new View[4];
        for (int i = 0; i < 4; i++) {
            final int dx = d[i][0], dy = d[i][1];
            bs[i] = repetidor(n[i], () -> {
                m.passo(dx, dy);
                s.salvar();
                desenhar();
            });
        }
        linha(l, bs);
    }

    private void pedirTecla(String titulo, IntConsumer gravar) {
        esperandoTitulo = titulo;
        esperando = gravar;
        preencher();
    }

    private void paginaEsperar(LinearLayout l) {
        TextView t = Estilo.texto(c, "⌨  Aperte a tecla desejada  🖱", 18, Estilo.TEXTO, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(22), dp(4), dp(6));
        l.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = Estilo.texto(c, "Qualquer tecla do teclado ou botão do mouse", 11, Estilo.SUB, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(dp(4), 0, dp(4), dp(18));
        l.addView(sub, new LinearLayout.LayoutParams(-1, -2));
        TextView cancelar = botao("Cancelar", false, this::cancelarEscolha);
        botaoCancelar = cancelar;
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(130), -2);
        p.gravity = Gravity.CENTER_HORIZONTAL;
        l.addView(cancelar, p);
    }

    // ---------- ícone do teclado ----------
    private void paginaHud(LinearLayout l) {
        if (subHud.equals("editar") && selecionado != null) {
            paginaEditar(l, selecionado);
            return;
        }
        String[] chaves = {"botoes", "andar", "vista", "perfis"};
        String[] nomes = {"Botões", "Andar (WASD)", "Vista (câmera)", "Perfis e salvar"};
        View[] abas = new View[4];
        for (int i = 0; i < 4; i++) {
            final String k = chaves[i];
            abas[i] = botao(nomes[i], subHud.equals(k), () -> {
                selecionado = null;
                abrirHud(k);
            });
        }
        linha(l, abas);
        if (subHud.equals("andar")) paginaAndar(l);
        else if (subHud.equals("vista")) paginaVista(l);
        else if (subHud.equals("perfis")) paginaPerfis(l);
        else paginaBotoes(l);
    }

    // primeiro a tecla; o botão nasce no meio e os ajustes ficam nos dois toques
    private void novoBotao() {
        pedirTecla("Novo botão", k -> {
            Mapa.Botao b = new Mapa.Botao();
            b.tecla = k;
            b.tamanho = s.mapa.tamGeral;
            b.alfa = s.mapa.alfaGeral;
            if (k == Mapa.MOUSE_E) {   // botão de atirar: clica, segura e mira
                b.tipo = "segurar";
            }
            int n = s.mapa.botoes.size();
            b.x = 0.40f + (n % 5) * 0.05f;
            b.y = 0.70f + (n / 5 % 3) * 0.09f;
            s.mapa.botoes.add(b);
            selecionado = b;
            aviso("Arraste até o lugar. Dois toques para ajustar.");
        });
    }

    private void botaoPronto(String nome, String tipo) {
        pedirTecla("Tecla: " + nome, k -> {
            Mapa.Botao b = criar(nome, tipo, k, 0.55f, 0.60f);
            selecionado = b;
            aviso("Arraste até o ícone no jogo.");
        });
    }

    private Mapa.Botao criar(String nome, String tipo, int tecla, float x, float y) {
        Mapa.Botao b = new Mapa.Botao();
        b.nome = nome;
        b.tipo = tipo;
        b.tecla = tecla;
        b.x = x;
        b.y = y;
        b.tamanho = s.mapa.tamGeral;
        b.alfa = s.mapa.alfaGeral;
        s.mapa.botoes.add(b);
        return b;
    }

    // perfil de partida para Free Fire: posições aproximadas, ajuste arrastando
    private void perfilFreeFire() {
        s.salvar();
        s.criarPerfil();
        Mapa m = s.mapa;
        m.joyLigado = true;
        m.vistaLigada = true;
        m.vistaX = 0.66f;
        m.vistaY = 0.36f;
        criar("Atirar", "segurar", Mapa.MOUSE_E, 0.85f, 0.66f);
        criar("Mira", "mira", Mapa.MOUSE_D, 0.93f, 0.50f);
        criar("Pular", "toque", android.view.KeyEvent.KEYCODE_SPACE, 0.94f, 0.70f);
        criar("Abaixar", "toque", android.view.KeyEvent.KEYCODE_C, 0.86f, 0.88f);
        criar("Deitar", "toque", android.view.KeyEvent.KEYCODE_Z, 0.94f, 0.88f);
        criar("Recarregar", "toque", android.view.KeyEvent.KEYCODE_R, 0.76f, 0.84f);
        criar("Gelo", "toque", android.view.KeyEvent.KEYCODE_Q, 0.74f, 0.66f);
        criar("Arma 1", "toque", android.view.KeyEvent.KEYCODE_1, 0.45f, 0.90f);
        criar("Arma 2", "toque", android.view.KeyEvent.KEYCODE_2, 0.55f, 0.90f);
        criar("Kit", "toque", android.view.KeyEvent.KEYCODE_4, 0.34f, 0.90f);
        criar("Granada", "habilidade", android.view.KeyEvent.KEYCODE_G, 0.66f, 0.90f);
        s.salvar();
        selecionado = null;
        perfilAberto = 0;
        aviso("Perfil pronto criado. Arraste cada botão até o ícone do jogo.");
        abrirHud("botoes");
        desenhar();
    }

    private void paginaBotoes(LinearLayout l) {
        linha(l, botao("+ Adicionar botão", true, this::novoBotao));
        linha(l, botao("+ Roda de granadas", false, () -> botaoPronto("Granada", "habilidade")),
                botao("+ Kit médico", false, () -> botaoPronto("Kit", "toque")));
        nota(l, "1. Aperte a tecla desejada (botão esquerdo = atirar).\n2. Arraste o botão até o lugar.\n"
                + "3. Toque 2 vezes nele para escolher toque, segurar, mira...");
    }

    private TextView tipo(Mapa.Botao b, int i) {
        String t = Mapa.TIPOS[i];
        return botao(Mapa.NOMES_TIPOS[i], b.tipo.equals(t), () -> {
            s.soltarTudo();
            b.tipo = t;
            s.salvar();
            preencher();
        });
    }

    private void secaoEditor(LinearLayout l, String nome) {
        TextView v = Estilo.texto(c, nome, 11, Estilo.LILAS, true);
        v.setPadding(dp(3), dp(9), dp(3), dp(3));
        l.addView(v);
    }

    // Editor de um botão: tipo, tempos e, recolhido, aparência e posição
    private void paginaEditar(LinearLayout l, Mapa.Botao b) {
        linha(l, botao("‹ Voltar", false, () -> {
                    selecionado = null;
                    abrirHud("botoes");
                }),
                botao("Tecla: " + Mapa.nomeTecla(b.tecla) + "  (trocar)", true,
                        () -> pedirTecla("Trocar a tecla", k -> b.tecla = k)),
                botao("Apagar", false, () -> {
                    s.soltarTudo();
                    s.mapa.botoes.remove(b);
                    selecionado = null;
                    s.salvar();
                    abrirHud("botoes");
                }));

        secaoEditor(l, "COMO O BOTÃO FUNCIONA");
        // 0 toque, 1 segurar, 2 mirar e soltar, 4 toque repetido
        linha(l, tipo(b, 0), tipo(b, 1), tipo(b, 2), tipo(b, 4));
        boolean outro = !(b.tipo.equals("toque") || b.tipo.equals("segurar") || b.tipo.equals("mira")
                || b.tipo.equals("turbo"));
        if (maisTipos || outro) {
            linha(l, tipo(b, 3), tipo(b, 5), tipo(b, 6));
            linha(l, tipo(b, 7), tipo(b, 8));
        }
        for (int i = 0; i < Mapa.TIPOS.length; i++) {
            if (Mapa.TIPOS[i].equals(b.tipo)) nota(l, Mapa.AJUDA_TIPOS[i]);
        }

        String t = b.tipo;
        secaoEditor(l, "TEMPOS");
        passo(l, "Delay (demora para tocar)", () -> b.atraso, v -> b.atraso = v, 0, 1000, 5, 50, " ms");
        if (!t.equals("alternar") && !t.equals("habilidade")) {
            String nome = t.equals("segurar") ? "Tempo mínimo apertado"
                    : t.equals("deslizar") ? "Duração do arrasto" : "Duração do toque";
            passo(l, nome, () -> b.duracao, v -> b.duracao = v, 0, 1500, 5, 50, " ms");
        }
        if (t.equals("turbo")) {
            passo(l, "Rapidez (toques por segundo)", () -> Math.round(1000f / b.intervalo),
                    v -> b.intervalo = Math.round(1000f / v), 2, 20, 1, 0, "");
        }
        if (t.equals("duplo")) {
            passo(l, "Intervalo entre os toques", () -> b.intervalo, v -> b.intervalo = v, 30, 500, 5, 50, " ms");
        }
        if (t.equals("mira")) {
            passo(l, "Conta como segurar após", () -> b.tempoMira, v -> b.tempoMira = v, 0, 1000, 10, 50, " ms");
        }
        if (t.equals("deslizar")) {
            String[] dir = {"Cima", "Baixo", "Esquerda", "Direita"};
            linha(l, botao("Direção: " + dir[b.direcao], false, () -> {
                b.direcao = (b.direcao + 1) % 4;
                s.salvar();
                preencher();
            }));
        }
        if (t.equals("deslizar") || t.equals("habilidade")) {
            passo(l, "Distância", () -> b.distancia, v -> b.distancia = v, 30, 400, 10, 0, "");
        }

        if (!t.equals("soltar")) {
            secaoEditor(l, "AO SOLTAR A TECLA");
            linha(l, chave("Tocar ao soltar", b.aoSoltar, () -> b.aoSoltar = !b.aoSoltar));
            if (b.aoSoltar) {
                passo(l, "Duração do toque", () -> b.soltarDuracao, v -> b.soltarDuracao = v, 0, 1500, 5, 50, " ms");
                passo(l, "Delay do toque", () -> b.soltarAtraso, v -> b.soltarAtraso = v, 0, 1000, 5, 50, " ms");
            }
        }

        secaoEditor(l, "MAIS");
        linha(l, botao(aparencia ? "Aparência e posição  ▲" : "Aparência e posição  ▼", aparencia, () -> {
                    aparencia = !aparencia;
                    preencher();
                }),
                botao(maisTipos ? "Outros tipos  ▲" : "Outros tipos  ▼", maisTipos, () -> {
                    maisTipos = !maisTipos;
                    preencher();
                }));
        if (!aparencia) return;
        passo(l, "Tamanho do botão", () -> b.tamanho, v -> b.tamanho = v, 28, 110, 2, 0, "");
        passo(l, "Visibilidade", () -> b.alfa, v -> b.alfa = v, 0, 100, 10, 0, "%");
        passo(l, "Mira enquanto ativo (100 = igual)", () -> b.precisao, v -> b.precisao = v, 10, 200, 5, 0, "%");
        ajusteFino(l, (dx, dy) -> {
            b.x = limite(b.x + dx / (float) camada.getWidth());
            b.y = limite(b.y + dy / (float) camada.getHeight());
        });
        linha(l, botao("Duplicar botão", false, () -> {
            try {
                Mapa.Botao n = Mapa.Botao.de(b.json());
                n.x = limite(n.x + 0.05f);
                s.mapa.botoes.add(n);
                selecionado = n;
            } catch (Exception ignorado) {
            }
            s.salvar();
            abrirHud("editar");
        }));
    }

    private void paginaAndar(LinearLayout l) {
        Mapa m = s.mapa;
        linha(l, chave("Analógico", m.joyLigado, () -> m.joyLigado = !m.joyLigado));
        if (!m.joyLigado) return;
        nota(l, "Coloque a cruz no centro do analógico do jogo.");
        ajusteFino(l, (dx, dy) -> {
            m.joyX = limite(m.joyX + dx / (float) camada.getWidth());
            m.joyY = limite(m.joyY + dy / (float) camada.getHeight());
        });
        passo(l, "Tamanho do círculo", () -> m.joyRaio, v -> {
            m.joyRaio = v;
            preencher();
        }, 30, 160, 2, 0, "");
        passo(l, "Raio do toque", () -> Math.max(20, m.joyRaio + m.joyExtra),
                v -> m.joyExtra = v - m.joyRaio, 20, 400, 2, 10, "");
        nota(l, "O toque acompanha o tamanho. Mudando o raio do toque, o círculo continua igual "
                + "(a linha pontilhada mostra até onde vai).");
        linha(l, botao("Igualar o toque ao tamanho", m.joyExtra == 0, () -> {
            m.joyExtra = 0;
            s.salvar();
            desenhar();
            preencher();
        }));
        String[] n = {"Frente", "Esquerda", "Trás", "Direita"};
        View[] t = new View[4];
        for (int i = 0; i < 4; i++) {
            final int j = i;
            t[i] = botao(n[i] + ": " + Mapa.nomeTecla(m.joyTeclas[i]), false,
                    () -> pedirTecla("Tecla para " + n[j], k -> m.joyTeclas[j] = k));
        }
        linha(l, t);
        linha(l, botao("Correr: " + Mapa.nomeTecla(m.joyCorrer), false,
                        () -> pedirTecla("Tecla de correr", k -> m.joyCorrer = k)),
                botao("Andar devagar: " + Mapa.nomeTecla(m.joyAndar), false,
                        () -> pedirTecla("Tecla de andar devagar", k -> m.joyAndar = k)));
        passo(l, "Força ao correr", () -> m.joyForcaCorrer, v -> m.joyForcaCorrer = v, 100, 300, 10, 0, "%");
        passo(l, "Força ao andar", () -> m.joyForcaAndar, v -> m.joyForcaAndar = v, 20, 90, 5, 0, "%");
    }

    private TextView botaoSuspender() {
        return botao("Tecla de suspensão: " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                        android.view.KeyEvent.KEYCODE_GRAVE)) + "  (trocar)", true,
                () -> pedirTecla("Tecla que troca entre seta e mira", k -> {
                    if (k == Mapa.MOUSE_E) aviso("O botão esquerdo é o clique da seta: escolha outro");
                    else s.prefs.edit().putInt("tecla_suspender", k).apply();
                }));
    }

    private void paginaVista(LinearLayout l) {
        Mapa m = s.mapa;
        linha(l, chave("Vista (o mouse gira a câmera)", m.vistaLigada, () -> m.vistaLigada = !m.vistaLigada));
        linha(l, botaoSuspender(),
                chave("Só enquanto segura", s.prefs.getBoolean("suspender_segurando", false),
                        () -> s.prefs.edit().putBoolean("suspender_segurando",
                                !s.prefs.getBoolean("suspender_segurando", false)).apply()));
        if (!m.vistaLigada) return;
        nota(l, "Deixe o círculo VISTA numa área livre do lado direito. A seta reaparece em cima dele.");
        passo(l, "Sensibilidade X (para os lados)", () -> m.sensX, v -> m.sensX = v, 1, 1000, 1, 25, "");
        passo(l, "Sensibilidade Y (cima e baixo)", () -> m.sensY, v -> m.sensY = v, 1, 1000, 1, 25, "");
        nota(l, "300 é o padrão. 100 é bem lento, 1000 é bem rápido.");
        barraAceleracao(l);
        linha(l, botao("Calibrar vista (grava a tela, 46 s)", true, () -> {
            abrirMenu(false);
            camada.postDelayed(s::calibrar, 500);
        }));
        nota(l, "No treino, parado e de frente para uma parede. Não toque em nada até o fim.");
        ajusteFino(l, (dx, dy) -> {
            m.vistaX = limite(m.vistaX + dx / (float) camada.getWidth());
            m.vistaY = limite(m.vistaY + dy / (float) camada.getHeight());
        });
    }

    private void barraAceleracao(LinearLayout l) {
        int atual = s.prefs.getInt("peso_mouse", 0);
        TextView rotulo = Estilo.texto(c, "Aceleração do mouse: " + atual, 11, Estilo.TEXTO, false);
        rotulo.setPadding(dp(3), dp(9), dp(3), dp(3));
        l.addView(rotulo);
        SeekBar barra = new SeekBar(c);
        barra.setMax(12);
        barra.setProgress(atual);
        barra.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int valor, boolean doUsuario) {
                rotulo.setText("Aceleração do mouse: " + valor);
                s.prefs.edit().putInt("peso_mouse", valor).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
            }
        });
        l.addView(barra, new LinearLayout.LayoutParams(-1, dp(36)));
        nota(l, "0 = normal. Quanto maior, mais peso no puxão rápido, principalmente para cima.");
    }

    private void copiar(Mapa m, int n) {
        ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("EduSense", m.codigo()));
        aviso("Código do Perfil " + n + " copiado. Guarde no WhatsApp.");
    }

    private void paginaPerfis(LinearLayout l) {
        linha(l, botao("+ Criar perfil", true, () -> {
                    s.criarPerfil();
                    selecionado = null;
                    perfilAberto = 0;
                    abrirHud("botoes");
                }),
                botao("Colar código", false, this::colar));
        linha(l, botao("+ Perfil pronto Free Fire", false, this::perfilFreeFire));
        for (int n : s.perfis()) {
            Mapa m = s.slot == n ? s.mapa : Mapa.carregar(s.prefs, s.pacote, n);
            linha(l, botao("Perfil " + n + "  ·  " + m.botoes.size() + " botões" + (s.slot == n ? "  ·  EM USO" : ""),
                    s.slot == n, () -> {
                        perfilAberto = perfilAberto == n ? 0 : n;
                        perfilApagar = 0;
                        preencher();
                    }));
            if (perfilAberto != n) continue;
            linha(l, botao("Usar", false, () -> {
                        s.salvar();
                        s.trocarPerfil(n);
                        selecionado = null;
                        desenhar();
                        preencher();
                    }),
                    botao("Editar", false, () -> {
                        s.salvar();
                        s.trocarPerfil(n);
                        selecionado = null;
                        abrirHud("botoes");
                    }),
                    botao("Compartilhar", false, () -> {
                        s.salvar();
                        copiar(Mapa.carregar(s.prefs, s.pacote, n), n);
                    }),
                    botao(perfilApagar == n ? "Confirmar?" : "Apagar", perfilApagar == n, () -> {
                        if (perfilApagar != n) {
                            perfilApagar = n;
                        } else {
                            s.apagarPerfil(n);
                            perfilApagar = perfilAberto = 0;
                            selecionado = null;
                            desenhar();
                        }
                        preencher();
                    }));
        }
        nota(l, "Tudo é salvo sozinho. Antes de desinstalar o app, use Compartilhar e guarde o código.");
    }

    // Para ler a área de transferência o painel precisa ter o foco por um instante
    private void colar() {
        colando = true;
        painelPar.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        atualizar(painel, painelPar);
        final View alvo = painel;
        alvo.postDelayed(() -> {
            colando = false;
            if (painel != alvo) return;
            ClipData d = ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
            Mapa novo = d == null || d.getItemCount() == 0 ? null
                    : Mapa.doCodigo(String.valueOf(d.getItemAt(0).getText()));
            // devolve o foco: o mouse volta a ser capturado
            painelPar.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            atualizar(painel, painelPar);
            if (novo == null) {
                aviso("Copie um código do EduSense antes");
            } else {
                s.soltarTudo();
                // perfil atual vazio recebe o código; senão vira um perfil novo
                if (!s.mapa.botoes.isEmpty() || s.mapa.joyLigado || s.mapa.vistaLigada) s.criarPerfil();
                s.mapa = novo;
                s.salvar();
                selecionado = null;
                aviso("Colado no Perfil " + s.slot);
            }
            desenhar();
            preencher();
        }, 300);
    }

    // ---------- ícone do mouse ----------
    private void paginaMouse(LinearLayout l) {
        nota(l, "Taxa do mouse (envios de movimento por segundo):");
        int[] taxas = {125, 250, 500, 1000, 1500, 0};
        View[] hz = new View[taxas.length];
        for (int i = 0; i < taxas.length; i++) {
            final int v = taxas[i];
            hz[i] = botao(v == 0 ? "Sem limite" : v + " Hz", s.prefs.getInt("mouse_hz", 0) == v, () -> {
                s.prefs.edit().putInt("mouse_hz", v).apply();
                preencher();
            });
        }
        linha(l, hz[0], hz[1], hz[2]);
        linha(l, hz[3], hz[4], hz[5]);
        passo(l, "Velocidade da seta", () -> s.prefs.getInt("seta_vel", 130),
                v -> s.prefs.edit().putInt("seta_vel", v).apply(), 10, 1000, 1, 25, "");
        passo(l, "Tamanho da seta", () -> s.prefs.getInt("seta_tam", 22),
                v -> {
                    s.prefs.edit().putInt("seta_tam", v).apply();
                    seta.invalidate();
                }, 10, 60, 1, 0, "");
        String[] nomes = {"Branca", "Roxa", "Ciano", "Verde", "Amarela", "Rosa"};
        View[] cores = new View[CORES_SETA.length];
        for (int i = 0; i < cores.length; i++) {
            final int n = i;
            cores[i] = botao(nomes[i], s.prefs.getInt("seta_cor", 0) == n
                    && !s.prefs.getBoolean("seta_skin_ativa", false), () -> {
                s.prefs.edit().putInt("seta_cor", n).putBoolean("seta_skin_ativa", false).apply();
                seta.semSkin();
                seta.invalidate();
                preencher();
            });
        }
        nota(l, "Cor da seta:");
        linha(l, cores);
    }

    // ---------- ícone da engrenagem ----------
    private void contador() {
        if (!FpsService.algumAtivo(s.prefs)) {
            c.stopService(new android.content.Intent(c, FpsService.class));
        } else if (!android.provider.Settings.canDrawOverlays(c)) {
            aviso("Permita 'Sobrepor a outros apps' na aba Mapeador do app");
        } else {
            FpsService.aplicar(c);
        }
    }

    private void paginaAjustes(LinearLayout l) {
        Mapa m = s.mapa;
        nota(l, "Todos os botões de uma vez (visibilidade 0 = invisível):");
        passo(l, "Visibilidade dos botões", () -> m.alfaGeral, v -> {
            m.alfaGeral = v;
            for (Mapa.Botao b : m.botoes) b.alfa = v;
        }, 0, 100, 5, 0, "%");
        passo(l, "Tamanho dos botões", () -> m.tamGeral, v -> {
            m.tamGeral = v;
            for (Mapa.Botao b : m.botoes) b.tamanho = v;
        }, 28, 110, 2, 0, "");
        linha(l, chave("Contador de FPS", s.prefs.getBoolean("fps_on", false), () -> {
                    s.prefs.edit().putBoolean("fps_on", !s.prefs.getBoolean("fps_on", false)).apply();
                    contador();
                }),
                chave("Temperatura", s.prefs.getBoolean("temp_on", false), () -> {
                    s.prefs.edit().putBoolean("temp_on", !s.prefs.getBoolean("temp_on", false)).apply();
                    contador();
                }));
        passo(l, "Tamanho do contador de FPS", () -> s.prefs.getInt("fps_tamanho", 14),
                v -> {
                    s.prefs.edit().putInt("fps_tamanho", v).apply();
                    contador();
                }, 8, 30, 1, 0, "");
        linha(l, chave("Mouse no mapeador", s.prefs.getBoolean("mouse_ligado", true), () -> {
                    s.prefs.edit().putBoolean("mouse_ligado", !s.prefs.getBoolean("mouse_ligado", true)).apply();
                    atualizarCaptura();
                }),
                botao("Esconder HUD: " + Mapa.nomeTecla(s.prefs.getInt("tecla_esconder",
                                android.view.KeyEvent.KEYCODE_F2)), false,
                        () -> pedirTecla("Tecla que esconde o HUD",
                                k -> s.prefs.edit().putInt("tecla_esconder", k).apply())));
        nota(l, "F1 mostra ou esconde o ícone E.");
        linha(l, botao("Fechar o mapeador", false, () -> {
            s.salvar();
            s.fecharOverlay();
        }));
    }
}
