package co.banconevado.embargos.aplicacion;

/** Rechazo de negocio. El mensaje llega al consumidor: no debe incluir datos personales. */
public class NegocioException extends RuntimeException {

    public enum CodigoEnum { CLIENTE_NO_EXISTE, CUENTA_NO_EXISTE, ORDEN_NO_EXISTE, OFICIO_EN_CONFLICTO, ABONO_EN_CONFLICTO }

    private final CodigoEnum codigo;

    public NegocioException(CodigoEnum codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public CodigoEnum codigo() {
        return codigo;
    }
}
