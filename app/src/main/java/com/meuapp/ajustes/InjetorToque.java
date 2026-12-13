package com.meuapp.ajustes;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

// Roda como shell (iniciado pelo Shizuku com app_process). Lê do stdin linhas no formato:
//   F n id x y id x y ...
// onde n é a quantidade de dedos ativos e cada dedo tem um id e a posição na tela em pixels.
//
// Caminho principal (uinput): o binário "mtouch" vem dentro do APK (assets/mtouch). Ele é copiado
// para /data/local/tmp e cria um touchscreen virtual pelo kernel. Os toques são mandados para ele.
// Se o mtouch não puder ser iniciado, o injetor usa o caminho antigo (InjectInputEvent via Shizuku).
// Erros são gravados em /data/local/tmp/injetor_log.txt.
public class InjetorToque {

    private static final int MAX = 10;
    private static final int ACAO_DOWN = 0, ACAO_UP = 1, ACAO_MOVE = 2;
    private static final int ACAO_POINTER_DOWN = 5, ACAO_POINTER_UP = 6, ACAO_CANCEL = 3;
    private static final String LOG = "/data/local/tmp/injetor_log.txt";
    private static final String BINARIO = "/data/local/tmp/edusensi_mtouch";

    private static Object gerenciador;
    private static Method injetar;
    private static int n = 0;
    private static final int[] ids = new int[MAX];
    private static final float[] xs = new float[MAX];
    private static final float[] ys = new float[MAX];
    private static long tempoBaixo = 0;

    // ---- caminho uinput ----
    private static BufferedWriter escritorMtouch;
    private static final int[] slotId = new int[MAX];      // id do dedo em cada slot (-1 = livre)
    private static final int[] ultimoX = new int[MAX];
    private static final int[] ultimoY = new int[MAX];
    private static int larguraNatural = 1080, alturaNatural = 2408; // tela na orientação natural do aparelho
    private static int rotacao = 0;                          // 0, 1 (90), 2 (180), 3 (270)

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

        for (int i = 0; i < MAX; i++) slotId[i] = -1;
        prepararUinput();

        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in));
            String linha;
            while ((linha = r.readLine()) != null) {
                try {
                    quadro(linha.trim().split("\\s+"));
                } catch (Exception erro) {
                    registrar("quadro: " + erro);
                }
            }
        } catch (Exception erro) {
            registrar("leitura: " + erro);
        }
        fecharUinput();
    }

    // Copia o mtouch do APK, inicia ele e lê o tamanho e a rotação da tela
    private static void prepararUinput() {
        try {
            if (!extrairBinario()) return;
            int[] tela = tamanhoTela();
            larguraNatural = tela[0];
            alturaNatural = tela[1];
            rotacao = lerRotacao();
            Process processo = new ProcessBuilder(BINARIO,
                    String.valueOf(larguraNatural), String.valueOf(alturaNatural))
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(new File(LOG)))
                    .start();
            escritorMtouch = new BufferedWriter(new OutputStreamWriter(processo.getOutputStream()));
            registrar("uinput iniciado " + larguraNatural + "x" + alturaNatural + " rotacao " + rotacao);
        } catch (Exception erro) {
            escritorMtouch = null;
            registrar("uinput indisponivel, usando injecao antiga: " + erro);
        }
    }

    private static boolean extrairBinario() throws Exception {
        String classpath = System.getenv("CLASSPATH");
        if (classpath == null || classpath.isEmpty()) {
            registrar("CLASSPATH nao encontrado");
            return false;
        }
        String apk = classpath.split(":")[0];
        new File(BINARIO).delete();
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry entrada = zip.getEntry("assets/mtouch");
            if (entrada == null) {
                registrar("mtouch nao esta no APK");
                return false;
            }
            try (InputStream in = zip.getInputStream(entrada);
                 FileOutputStream out = new FileOutputStream(BINARIO)) {
                byte[] buffer = new byte[65536];
                int lidos;
                while ((lidos = in.read(buffer)) > 0) out.write(buffer, 0, lidos);
            }
        }
        new ProcessBuilder("chmod", "755", BINARIO).start().waitFor();
        return true;
    }

    // Tamanho natural da tela (wm size). Usa "Override size" se existir, senão "Physical size"
    private static int[] tamanhoTela() {
        int[] padrao = {1080, 2408};
        try {
            Process p = new ProcessBuilder("wm", "size").redirectErrorStream(true).start();
            BufferedReader leitor = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String linha;
            String achado = null;
            while ((linha = leitor.readLine()) != null) {
                if (linha.matches(".*\\d+x\\d+.*")) achado = linha;
            }
            p.waitFor();
            if (achado != null) {
                Matcher m = Pattern.compile("(\\d+)x(\\d+)").matcher(achado);
                if (m.find()) {
                    padrao[0] = Integer.parseInt(m.group(1));
                    padrao[1] = Integer.parseInt(m.group(2));
                }
            }
        } catch (Exception erro) {
            registrar("wm size: " + erro);
        }
        return padrao;
    }

    // Rotação atual: 0, 1 (90), 2 (180) ou 3 (270)
    private static int lerRotacao() {
        try {
            Process p = new ProcessBuilder("sh", "-c", "dumpsys window | grep mCurrentRotation")
                    .redirectErrorStream(true).start();
            BufferedReader leitor = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String linha;
            int achado = 0;
            while ((linha = leitor.readLine()) != null) {
                Matcher m = Pattern.compile("ROTATION_(\\d+)").matcher(linha);
                if (m.find()) {
                    achado = Integer.parseInt(m.group(1)) / 90;
                    break;
                }
            }
            p.waitFor();
            return achado;
        } catch (Exception erro) {
            registrar("rotacao: " + erro);
            return 0;
        }
    }

    // Converte a posição que o app manda (orientação atual) para a orientação natural do painel
    private static int[] converter(float x, float y) {
        int xi = Math.round(x), yi = Math.round(y);
        int px, py;
        if (rotacao == 1) {
            px = (larguraNatural - 1) - yi;
            py = xi;
        } else if (rotacao == 3) {
            px = yi;
            py = (alturaNatural - 1) - xi;
        } else if (rotacao == 2) {
            px = (larguraNatural - 1) - xi;
            py = (alturaNatural - 1) - yi;
        } else {
            px = xi;
            py = yi;
        }
        px = Math.max(0, Math.min(larguraNatural - 1, px));
        py = Math.max(0, Math.min(alturaNatural - 1, py));
        return new int[]{px, py};
    }

    private static int slotDe(int id) {
        for (int s = 0; s < MAX; s++) if (slotId[s] == id) return s;
        return -1;
    }

    // Faixa de slots de cada motor: toques normais 0-7, vista 8-9 (alterna para o re-ancoramento), seta 9
    private static int[] faixa(int id) {
        if (id == -2) return new int[]{9, 9};
        if (id >= 3000000) return new int[]{8, 9};
        return new int[]{0, 7};
    }

    private static int slotLivre(int lo, int hi) {
        for (int s = lo; s <= hi; s++) if (slotId[s] < 0) return s;
        return -1;
    }

    // Manda para o mtouch: D (dedo novo), U (dedo que saiu), M (dedo que mexeu)
    private static void quadroUinput(int[] nIds, float[] nX, float[] nY, int novo) throws Exception {
        StringBuilder saida = new StringBuilder();

        // 1) dedo novo ganha um slot e encosta primeiro
        for (int i = 0; i < novo; i++) {
            if (slotDe(nIds[i]) >= 0) continue;
            int[] f = faixa(nIds[i]);
            int s = slotLivre(f[0], f[1]);
            if (s < 0) continue;
            slotId[s] = nIds[i];
            int[] p = converter(nX[i], nY[i]);
            ultimoX[s] = p[0];
            ultimoY[s] = p[1];
            saida.append("D ").append(s).append(' ').append(p[0]).append(' ').append(p[1]).append('\n');
        }

        // 2) dedo que saiu é levantado
        for (int s = 0; s < MAX; s++) {
            if (slotId[s] >= 0 && indice(nIds, novo, slotId[s]) < 0) {
                saida.append("U ").append(s).append('\n');
                slotId[s] = -1;
            }
        }

        // 3) dedo que mexeu manda posição nova
        for (int i = 0; i < novo; i++) {
            int s = slotDe(nIds[i]);
            if (s < 0) continue;
            int[] p = converter(nX[i], nY[i]);
            if (p[0] != ultimoX[s] || p[1] != ultimoY[s]) {
                ultimoX[s] = p[0];
                ultimoY[s] = p[1];
                saida.append("M ").append(s).append(' ').append(p[0]).append(' ').append(p[1]).append('\n');
            }
        }

        if (saida.length() > 0) {
            escritorMtouch.write(saida.toString());
            escritorMtouch.flush();
        }
    }

    // Solta todos os dedos do uinput e encerra o mtouch (ele destrói o dispositivo virtual ao sair)
    private static void fecharUinput() {
        if (escritorMtouch == null) return;
        try {
            StringBuilder saida = new StringBuilder();
            for (int s = 0; s < MAX; s++) {
                if (slotId[s] >= 0) {
                    saida.append("U ").append(s).append('\n');
                    slotId[s] = -1;
                }
            }
            escritorMtouch.write(saida.toString());
            escritorMtouch.close();
        } catch (Exception erro) {
            registrar("fechar uinput: " + erro);
        }
        escritorMtouch = null;
    }

    // "R": cancela qualquer toque aberto
    private static void resetar() throws Exception {
        if (escritorMtouch != null) {
            StringBuilder saida = new StringBuilder();
            for (int s = 0; s < MAX; s++) {
                if (slotId[s] >= 0) {
                    saida.append("U ").append(s).append('\n');
                    slotId[s] = -1;
                }
            }
            escritorMtouch.write(saida.toString());
            escritorMtouch.flush();
            registrar("reset uinput");
            return;
        }
        if (n == 0) {
            ids[0] = 0;
            xs[0] = 0f;
            ys[0] = 0f;
            n = 1;
        }
        enviar(ACAO_CANCEL);
        n = 0;
        registrar("reset");
    }

    private static void quadro(String[] p) throws Exception {
        if (p.length >= 1 && p[0].equals("R")) {
            resetar();
            return;
        }
        // "M acao x y": arraste da seta como EVENTO DE MOUSE (botão esquerdo). Só funciona no menu.
        if (p.length >= 4 && p[0].equals("M")) {
            enviarMouse(Integer.parseInt(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]));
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

        if (escritorMtouch != null) {
            quadroUinput(nIds, nX, nY, novo);
            return;
        }

        // Caminho antigo (injectInputEvent)
        // 1) quem entrou na lista é colocado no chão PRIMEIRO
        for (int i = 0; i < novo; i++) {
            if (indice(ids, n, nIds[i]) < 0 && n < MAX) {
                ids[n] = nIds[i];
                xs[n] = nX[i];
                ys[n] = nY[i];
                n++;
                if (n == 1) {
                    tempoBaixo = SystemClock.uptimeMillis();
                    enviar(ACAO_DOWN);
                } else {
                    enviar(ACAO_POINTER_DOWN | ((n - 1) << 8));
                }
            }
        }

        // 2) quem saiu da lista é levantado (de trás para frente)
        for (int i = n - 1; i >= 0; i--) {
            if (indice(nIds, novo, ids[i]) < 0) {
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
        injetar.invoke(gerenciador, ev, 0);
        ev.recycle();
    }

    // Evento de mouse (botão esquerdo pressionado)
    private static long mouseTempo = 0;

    private static void enviarMouse(int acao, float x, float y) throws Exception {
        long agora = SystemClock.uptimeMillis();
        if (acao == 0) mouseTempo = agora;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = acao == 1 ? 0f : 1f;
        coords[0].size = 1f;
        int botoes = acao == 1 ? 0 : MotionEvent.BUTTON_PRIMARY;
        MotionEvent ev = MotionEvent.obtain(mouseTempo, agora, acao, 1, props, coords,
                0, botoes, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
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
