package com.meuapp.ajustes;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;

// Roda como shell (iniciado pelo Shizuku com app_process). Lê do stdin linhas no formato:
//   F n id x y id x y ...      -> estado dos dedos do app (joystick, toques, botões)
//   V 1 ox oy kx ky mw mh passo -> liga a vista: um dedo fixo em (ox,oy), movido pelo mouse
//   V 0                         -> desliga a vista (levanta o dedo)
//   R                           -> cancela tudo
// A vista é movida AQUI, no injetor: o injetor lê o mouse direto do sistema (getevent) e anda
// o dedo da vista em passos pequenos a cada 8 ms. Assim não depende da captura do app.
// Injeta no sistema UM fluxo de toque com todos os dedos juntos. Quem sai da lista é levantado.
// Erros são gravados em /data/local/tmp/injetor_log.txt.
public class InjetorToque {

    private static final int MAX = 10;
    private static final int ACAO_DOWN = 0, ACAO_UP = 1, ACAO_MOVE = 2;
    private static final int ACAO_POINTER_DOWN = 5, ACAO_POINTER_UP = 6, ACAO_CANCEL = 3;
    private static final String LOG = "/data/local/tmp/injetor_log.txt";
    private static final int VISTA_BASE = 900000;   // ids do dedo da vista (nunca batem com os ids do app)

    private static final Object LOCK = new Object();

    private static Object gerenciador;
    private static Method injetar;
    private static int n = 0;
    private static final int[] ids = new int[MAX];
    private static final float[] xs = new float[MAX];
    private static final float[] ys = new float[MAX];
    private static long tempoBaixo = 0;

    // estado da vista
    private static boolean vOn = false;
    private static int vId = VISTA_BASE;
    private static float vOx, vOy, vX, vY, vKx, vKy, vMeiaW, vMeiaH, vPasso;
    private static boolean vCirculo;
    private static float pendX = 0, pendY = 0;

    public static void main(String[] args) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "input");
            Class<?> iface = Class.forName("android.hardware.input.IInputManager");
            Class<?> stub = Class.forName("android.hardware.input.IInputManager$Stub");
            gerenciador = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            injetar = iface.getMethod("injectInputEvent", InputEvent.class, int.class);
            registrar("iniciado");
        } catch (Exception erro) {
            registrar("falha ao iniciar: " + erro);
            return;
        }

        iniciarLeitorMouse();
        iniciarPassosVista();

        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in));
            String linha;
            while ((linha = r.readLine()) != null) {
                try {
                    String[] p = linha.trim().split("\\s+");
                    synchronized (LOCK) {
                        quadro(p);
                    }
                } catch (Exception erro) {
                    registrar("quadro: " + erro);
                }
            }
        } catch (Exception erro) {
            registrar("leitura: " + erro);
        }
    }

    // ---------- Leitor do mouse (getevent): só linhas de movimento relativo (EV_REL) ----------
    private static void iniciarLeitorMouse() {
        Thread t = new Thread(() -> {
            try {
                Process pr = new ProcessBuilder("getevent", "-lt").redirectErrorStream(true).start();
                BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()));
                String l;
                long dx = 0, dy = 0;
                while ((l = r.readLine()) != null) {
                    if (l.contains("SYN_REPORT")) {
                        if (dx != 0 || dy != 0) acumularMouse(dx, dy);
                        dx = 0;
                        dy = 0;
                    } else if (l.contains("EV_REL")) {
                        String[] p = l.trim().split("\\s+");
                        if (p.length < 2) continue;
                        long v = Long.parseLong(p[p.length - 1], 16);
                        int valor = (int) v;   // ffffffff vira -1
                        if (l.contains("REL_X")) dx += valor;
                        else if (l.contains("REL_Y")) dy += valor;
                    }
                }
                registrar("leitor do mouse terminou");
            } catch (Exception erro) {
                registrar("leitor do mouse: " + erro);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void acumularMouse(long dx, long dy) {
        synchronized (LOCK) {
            if (!vOn) return;
            pendX += dx * vKx;
            pendY += dy * vKy;
        }
    }

    // ---------- Passos da vista: um passo pequeno a cada 8 ms, para o giro ser contínuo ----------
    private static void iniciarPassosVista() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(8);
                } catch (InterruptedException ignorado) {
                }
                try {
                    synchronized (LOCK) {
                        if (vOn && (pendX != 0 || pendY != 0)) passoVista();
                    }
                } catch (Exception erro) {
                    registrar("passo vista: " + erro);
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void passoVista() throws Exception {
        float sx = Math.max(-vPasso, Math.min(vPasso, pendX));
        float sy = Math.max(-vPasso, Math.min(vPasso, pendY));
        pendX -= sx;
        pendY -= sy;
        float nx = vX + sx;
        float ny = vY + sy;
        boolean fora;
        if (vCirculo) {
            fora = Math.hypot(nx - vOx, ny - vOy) > vMeiaW;
        } else {
            fora = Math.abs(nx - vOx) > vMeiaW || Math.abs(ny - vOy) > vMeiaH;
        }
        if (fora) {
            // sem borda: o dedo novo entra no centro antes do antigo sair (o giro continua)
            int antigo = vId;
            vId++;
            pressionar(vId, vOx, vOy);
            soltar(antigo);
            vX = vOx;
            vY = vOy;
            return;
        }
        vX = nx;
        vY = ny;
        int k = indice(ids, n, vId);
        if (k >= 0) {
            xs[k] = vX;
            ys[k] = vY;
            enviar(ACAO_MOVE);
        }
    }

    private static void vistaLigar(String[] p) throws Exception {
        // V 1 ox oy kx ky mw mh passo  (mh <= 0 = área circular de raio mw)
        vOx = Float.parseFloat(p[2]);
        vOy = Float.parseFloat(p[3]);
        vKx = Float.parseFloat(p[4]);
        vKy = Float.parseFloat(p[5]);
        vMeiaW = Float.parseFloat(p[6]);
        vMeiaH = Float.parseFloat(p[7]);
        vPasso = Float.parseFloat(p[8]);
        vCirculo = vMeiaH <= 0;
        pendX = 0;
        pendY = 0;
        if (vOn) soltar(vId);
        vId++;
        vX = vOx;
        vY = vOy;
        vOn = true;
        pressionar(vId, vOx, vOy);
        registrar("vista ligada");
    }

    private static void vistaDesligar() throws Exception {
        if (!vOn) return;
        vOn = false;
        pendX = 0;
        pendY = 0;
        soltar(vId);
        registrar("vista desligada");
    }

    // ---------- Frame de dedos ----------
    // "R": cancela qualquer toque injetado que ainda esteja aberto no sistema
    private static void resetar() throws Exception {
        if (n == 0) {
            ids[0] = 0;
            xs[0] = 0f;
            ys[0] = 0f;
            n = 1;
        }
        enviar(ACAO_CANCEL);
        n = 0;
        vOn = false;
        pendX = 0;
        pendY = 0;
        registrar("reset");
    }

    private static void quadro(String[] p) throws Exception {
        if (p.length >= 1 && p[0].equals("R")) {
            resetar();
            return;
        }
        if (p.length >= 2 && p[0].equals("V")) {
            if (p[1].equals("0")) vistaDesligar();
            else if (p.length >= 9) vistaLigar(p);
            return;
        }
        if (p.length < 2 || !p[0].equals("F")) return;
        int novo = Math.min(MAX, Integer.parseInt(p[1]));
        int[] nIds = new int[novo];
        float[] nX = new float[novo];
        float[] nY = new float[novo];
        for (int i = 0; i < novo; i++) {
            nIds[i] = Integer.parseInt(p[2 + i * 3]);
            nX[i] = Float.parseFloat(p[3 + i * 3]);
            nY[i] = Float.parseFloat(p[4 + i * 3]);
        }

        // 1) quem entrou na lista é colocado no chão PRIMEIRO (troca de toque sem buraco)
        for (int i = 0; i < novo; i++) {
            if (indice(ids, n, nIds[i]) < 0 && n < MAX) {
                pressionarComPosicao(nIds[i], nX[i], nY[i]);
            }
        }

        // 2) quem saiu da lista é levantado, menos o dedo da vista (ele é controlado pelo próprio injetor)
        for (int i = n - 1; i >= 0; i--) {
            if (indice(nIds, novo, ids[i]) < 0 && !(vOn && ids[i] == vId)) {
                if (n == 1) {
                    enviar(ACAO_UP);
                    n = 0;
                } else {
                    enviar(ACAO_POINTER_UP | (i << 8));
                    remover(i);
                }
            }
        }

        // 3) quem continua e mexeu manda MOVE com todos os dedos juntos
        boolean mexeu = false;
        for (int i = 0; i < novo; i++) {
            int k = indice(ids, n, nIds[i]);
            if (k >= 0 && (xs[k] != nX[i] || ys[k] != nY[i])) {
                xs[k] = nX[i];
                ys[k] = nY[i];
                mexeu = true;
            }
        }
        if (mexeu && n > 0) enviar(ACAO_MOVE);
    }

    private static void pressionarComPosicao(int id, float x, float y) throws Exception {
        ids[n] = id;
        xs[n] = x;
        ys[n] = y;
        n++;
        if (n == 1) {
            tempoBaixo = SystemClock.uptimeMillis();
            enviar(ACAO_DOWN);
        } else {
            enviar(ACAO_POINTER_DOWN | ((n - 1) << 8));
        }
    }

    // o dedo da vista entra no centro (usa a mesma rotina de entrada dos outros dedos)
    private static void pressionar(int id, float x, float y) throws Exception {
        if (n >= MAX) return;
        pressionarComPosicao(id, x, y);
    }

    // levanta um dedo pelo id, sem mexer nos outros
    private static void soltar(int id) throws Exception {
        int i = indice(ids, n, id);
        if (i < 0) return;
        if (n == 1) {
            enviar(ACAO_UP);
            n = 0;
        } else {
            enviar(ACAO_POINTER_UP | (i << 8));
            remover(i);
        }
    }

    private static int indice(int[] vetor, int tamanho, int id) {
        for (int i = 0; i < tamanho; i++) {
            if (vetor[i] == id) return i;
        }
        return -1;
    }

    private static void remover(int i) {
        for (int j = i; j < n - 1; j++) {
            ids[j] = ids[j + 1];
            xs[j] = xs[j + 1];
            ys[j] = ys[j + 1];
        }
        n--;
    }

    private static void enviar(int acao) throws Exception {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = ids[i];
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = xs[i];
            coords[i].y = ys[i];
            coords[i].pressure = 1f;
            coords[i].size = 1f;
        }
        long agora = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(tempoBaixo, agora, acao, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        // modo 0 (assíncrono): é o modo com que o arrastar da seta ficou fluido
        injetar.invoke(gerenciador, ev, 0);
        ev.recycle();
    }

    private static void registrar(String texto) {
        try (PrintWriter w = new PrintWriter(new FileWriter(LOG, true))) {
            w.println(texto);
        } catch (Exception ignorado) {
        }
    }
}
