package co.banconevado.embargos.persistencia;

import io.r2dbc.spi.R2dbcException;
import io.r2dbc.spi.R2dbcNonTransientResourceException;
import io.r2dbc.spi.R2dbcTimeoutException;
import java.util.Set;

/**
 * Reconoce los errores de la base que se resuelven repitiendo la solicitud. Se mira la causa y no la excepción
 * de Spring, que usa el mismo tipo para un bloqueo vencido y para fallas permanentes.
 */
public final class ErroresTransitorios {

    private static final Set<String> ESTADOS_SQL = Set.of(
            "55P03",  // venció la espera de un bloqueo
            "57014",  // venció el tiempo de la consulta
            "40001",  // conflicto de serialización
            "40P01",  // interbloqueo
            "53300",  // PostgreSQL sin conexiones libres
            "57P01",  // PostgreSQL se está apagando
            "57P03"); // PostgreSQL está arrancando

    private ErroresTransitorios() {
    }

    public static boolean es(Throwable error) {
        for (Throwable causa = error; causa != null; causa = causa.getCause()) {
            if (causa instanceof R2dbcException e) {
                return esTransitorio(e);
            }
        }
        return false;
    }

    private static boolean esTransitorio(R2dbcException e) {
        if (e instanceof R2dbcTimeoutException) {
            return true; // no hubo una conexión libre en el pool a tiempo
        }
        String estado = e.getSqlState();
        // Sin estado SQL, PostgreSQL no llegó a responder: conexión rechazada o cortada.
        return estado == null ? e instanceof R2dbcNonTransientResourceException
                : estado.startsWith("08") || ESTADOS_SQL.contains(estado);
    }
}
