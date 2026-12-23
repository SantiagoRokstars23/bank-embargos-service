package co.banconevado.embargos.dominio;

/** Ley 1581: en los registros solo aparecen los últimos cuatro caracteres. */
public final class Enmascarar {

    private Enmascarar() {
    }

    public static String dato(String valor) {
        return valor == null || valor.length() <= 4 ? "****" : "****" + valor.substring(valor.length() - 4);
    }
}
