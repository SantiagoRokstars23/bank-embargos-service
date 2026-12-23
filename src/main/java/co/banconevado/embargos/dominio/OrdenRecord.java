package co.banconevado.embargos.dominio;

/** La secuencia representa el orden de llegada (artículo 8). */
public record OrdenRecord(long secuencia, String oficio, String documento, TipoOrdenEnum tipo, long valor, long retenido,
                    EstadoOrdenEnum estado) {

    public static OrdenRecord nueva(String oficio, String documento, TipoOrdenEnum tipo, long valor) {
        return new OrdenRecord(0, oficio, documento, tipo, valor, 0, EstadoOrdenEnum.VIGENTE);
    }

    public long faltante() {
        return valor - retenido;
    }

    /** Artículo 9: CUMPLIDA cuando lo retenido iguala el valor. */
    public OrdenRecord retener(long adicional) {
        long total = retenido + adicional;
        return new OrdenRecord(secuencia, oficio, documento, tipo, valor, total,
                total == valor ? EstadoOrdenEnum.CUMPLIDA : estado);
    }

    @Override
    public String toString() {
        return "Orden[" + oficio + ", " + Enmascarar.dato(documento) + "]";
    }
}
