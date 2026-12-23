package co.banconevado.embargos.dominio;

/** La secuencia representa el orden de llegada (artículo 8). */
public record Orden(long secuencia, String oficio, String documento, TipoOrden tipo, long valor, long retenido) {

    public long faltante() {
        return valor - retenido;
    }

    /** Artículo 9: CUMPLIDA cuando lo retenido iguala el valor. */
    public EstadoOrden estado() {
        return faltante() == 0 ? EstadoOrden.CUMPLIDA : EstadoOrden.VIGENTE;
    }

    @Override
    public String toString() {
        return "Orden[" + oficio + ", " + Enmascarar.dato(documento) + "]";
    }
}
