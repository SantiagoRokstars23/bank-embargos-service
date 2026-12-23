package co.banconevado.embargos.dominio;

public record Cuenta(String numero, String documento, TipoCuenta tipo, long saldoDisponible) {
}
