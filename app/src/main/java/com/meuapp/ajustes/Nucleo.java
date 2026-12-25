package com.meuapp.ajustes;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;

// Comandos pelo Shizuku, usados por todas as partes do app.
final class Nucleo {

    private Nucleo() {
    }

    static boolean pronto() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable erro) {
            return false;
        }
    }

    static Process abrirProcesso(String script) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", script}, null, null);
    }

    // Roda um comando e devolve o texto da resposta. Nunca chame na thread da tela.
    static String executar(String cmd) {
        StringBuilder saida = new StringBuilder();
        Process p = null;
        try {
            p = abrirProcesso("(" + cmd + ") 2>&1");
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String linha;
            while ((linha = r.readLine()) != null) saida.append(linha).append('\n');
            p.waitFor();
        } catch (Exception erro) {
            saida.append("Erro: ").append(erro.getMessage());
        } finally {
            if (p != null) p.destroy();
        }
        return saida.toString();
    }
}
