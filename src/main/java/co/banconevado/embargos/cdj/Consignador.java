package co.banconevado.embargos.cdj;

import co.banconevado.embargos.cdj.ClienteCdj.Resultado;
import co.banconevado.embargos.cdj.ConsignacionRepositorio.PendienteRecord;
import co.banconevado.embargos.dominio.Enmascarar;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Consigna las retenciones PENDIENTES fuera de la transacción del abono.
 *
 * <p>La CDJ solo reconoce una referencia repetida durante 30 minutos. Por eso, si un envío quedó incierto,
 * nunca se reenvía sin antes consultar, y una consulta vacía solo vale cuando ya pasó el plazo de 60 s
 * en que el depósito puede tardar en aparecer.
 *
 * <p>Si la CDJ rechaza la credencial, esta réplica deja de llamarla hasta que se reinicie con la correcta. Las
 * retenciones siguen PENDIENTES en la base.
 */
@Component
public class Consignador {

    private static final Logger log = LoggerFactory.getLogger(Consignador.class);

    /** 60 s de la CDJ + hasta 15 s de nuestro envío + margen. */
    static final Duration ESPERA_TRAS_ENVIO = Duration.ofSeconds(90);
    /** Mayor que consultar + enviar (15 s + 15 s). */
    static final Duration RESERVA = Duration.ofMinutes(2);
    static final Duration ESPERA_MAXIMA = Duration.ofMinutes(15);
    private static final Duration PAUSA_SIN_TRABAJO = Duration.ofSeconds(1);
    private static final long HORAS_DE_ALERTA = 20;

    private final ConsignacionRepositorio repositorio;
    private final ClienteCdj cdj;
    private final CdjPropiedadesRecord propiedades;
    private final AtomicBoolean suspendido = new AtomicBoolean();
    private Disposable trabajadores = Disposables.disposed();

    Consignador(ConsignacionRepositorio repositorio, ClienteCdj cdj, CdjPropiedadesRecord propiedades) {
        this.repositorio = repositorio;
        this.cdj = cdj;
        this.propiedades = propiedades;
    }

    @EventListener(ApplicationReadyEvent.class)
    void iniciar() {
        if (propiedades.trabajadores() > 0) {
            trabajadores = Flux.range(0, propiedades.trabajadores())
                    .flatMap(i -> trabajar(), propiedades.trabajadores()).subscribe();
        }
    }

    @PreDestroy
    void detener() {
        trabajadores.dispose();
    }

    private Flux<Void> trabajar() {
        return Mono.defer(this::procesarSiguiente)
                .onErrorResume(e -> {
                    log.error("Falló un ciclo de consignación: {}", e.getClass().getName());
                    return Mono.just(false);
                })
                .flatMap(hubo -> hubo ? Mono.<Void>empty() : Mono.delay(PAUSA_SIN_TRABAJO).then())
                .repeat(() -> !suspendido.get());
    }

    /** Procesa una retención; falso si no hay ninguna lista o si la consignación está suspendida. */
    public Mono<Boolean> procesarSiguiente() {
        return Mono.defer(() -> suspendido.get() ? Mono.just(false)
                : repositorio.reservar(RESERVA)
                        .flatMap(p -> consignar(p).thenReturn(true))
                        .defaultIfEmpty(false));
    }

    private Mono<Void> consignar(PendienteRecord p) {
        if (p.horasPendiente() >= HORAS_DE_ALERTA) {
            log.error("ALERTA: retención referencia={} lleva {} h sin consignar (límite 24 h)",
                    p.referencia(), p.horasPendiente());
        }
        if (p.ultimoEnvio() == null) {
            return enviar(p);
        }
        return cdj.consultar(p.referencia()).materialize().flatMap(consulta -> {
            if (consulta.isOnError()) {
                if (ClienteCdj.esCredencialInvalida(consulta.getThrowable())) {
                    return suspender(p);
                }
                return reintentarLuego(p, "consulta fallida: " + consulta.getThrowable().getClass().getSimpleName());
            }
            var depositos = consulta.get();
            if (depositos.size() > 1) {
                log.error("ALERTA: la CDJ tiene {} depósitos para referencia={}", depositos.size(), p.referencia());
            }
            if (!depositos.isEmpty()) {
                return constituir(p, depositos.getFirst());
            }
            return p.segundosDesdeEnvio() < ESPERA_TRAS_ENVIO.toSeconds()
                    ? repositorio.reprogramar(p, ESPERA_TRAS_ENVIO.minusSeconds(p.segundosDesdeEnvio()))
                    : enviar(p);
        });
    }

    private Mono<Void> enviar(PendienteRecord p) {
        return repositorio.marcarEnvio(p).filter(vigente -> vigente)
                .flatMap(vigente -> cdj.depositar(p.referencia(), p.oficio(), p.documento(), p.valor()))
                .flatMap(resultado -> switch (resultado) {
                    case Resultado.ConstituidoRecord c -> constituir(p, c.numeroDeposito());
                    case Resultado.RechazadoRecord r -> {
                        // El motivo queda en la base y no en el registro: puede traer datos del cliente.
                        log.error("ALERTA: la CDJ rechazó referencia={} oficio={} cuenta={}; requiere revisión",
                                p.referencia(), p.oficio(), Enmascarar.dato(p.cuenta()));
                        yield repositorio.rechazado(p, r.motivo());
                    }
                    case Resultado.NoDisponibleRecord n ->
                            repositorio.deshacerEnvio(p).then(reintentarLuego(p, "CDJ no disponible (503)"));
                    case Resultado.CredencialInvalidaRecord c -> suspender(p);
                    case Resultado.InciertoRecord i -> reintentarLuego(p, "resultado incierto: " + i.causa());
                });
    }

    private Mono<Void> constituir(PendienteRecord p, String numeroDeposito) {
        return repositorio.constituido(p, numeroDeposito).doOnSuccess(v ->
                log.info("Depósito constituido referencia={} oficio={} cuenta={} intento={}",
                        p.referencia(), p.oficio(), Enmascarar.dato(p.cuenta()), p.intento()));
    }

    /** Conserva la marca de envío: al recuperarse se consultará antes de reenviar. */
    private Mono<Void> suspender(PendienteRecord p) {
        if (suspendido.compareAndSet(false, true)) {
            log.error("ALERTA: la CDJ rechazó la credencial. Consignación suspendida en esta réplica; "
                    + "corrija CDJ_API_KEY y reinicie. Las retenciones siguen pendientes");
        }
        return repositorio.reprogramar(p, ESPERA_TRAS_ENVIO);
    }

    private Mono<Void> reintentarLuego(PendienteRecord p, String causa) {
        Duration espera = espera(p.intento());
        log.warn("Consignación aplazada {} s referencia={} intento={}: {}",
                espera.toSeconds(), p.referencia(), p.intento(), causa);
        return repositorio.reprogramar(p, espera);
    }

    /** 90 s, 3 min, 6 min, 12 min y luego cada 15 min, sin límite de intentos. */
    static Duration espera(int intento) {
        Duration exponencial = ESPERA_TRAS_ENVIO.multipliedBy(1L << Math.min(intento - 1, 10));
        return exponencial.compareTo(ESPERA_MAXIMA) > 0 ? ESPERA_MAXIMA : exponencial;
    }
}
