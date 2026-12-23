package co.banconevado.embargos.dominio;

/** La secuencia representa el orden de llegada (artículo 8). */
public record Orden(long secuencia, String oficio, String documento, TipoOrden tipo, long valor, long retenido,
                    EstadoOrden estado) {

    public static Orden nueva(String oficio, String documento, TipoOrden tipo, long valor) {
        return new Orden(0, oficio, documento, tipo, valor, 0, EstadoOrden.VIGENTE);
    }

    public long faltante() {
        return valor - retenido;
    }

    /** Artículo 9: CUMPLIDA cuando lo retenido iguala el valor. */
    public Orden retener(long adicional) {
        long total = retenido + adicional;
        return new Orden(secuencia, oficio, documento, tipo, valor, total,
                total == valor ? EstadoOrden.CUMPLIDA : estado);
    }

    @Override
    public String toString() {
        return "Orden[" + oficio + ", " + Enmascarar.dato(documento) + "]";
    }
}
