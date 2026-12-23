package co.banconevado.embargos.dominio;

public record CuentaRecord(String numero, String documento, TipoCuentaEnum tipo, long saldoDisponible) {

    @Override
    public String toString() {
        return "Cuenta[" + Enmascarar.dato(numero) + "]";
    }
}
