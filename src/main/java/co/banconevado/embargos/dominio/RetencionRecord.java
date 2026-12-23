package co.banconevado.embargos.dominio;

public record RetencionRecord(String oficio, String cuenta, long valor) {

    @Override
    public String toString() {
        return "Retencion[" + oficio + ", " + Enmascarar.dato(cuenta) + ", " + valor + "]";
    }
}
