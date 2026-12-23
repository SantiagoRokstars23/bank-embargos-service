package co.banconevado.embargos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApiTest extends BaseIntegracion {

    @Test
    @DisplayName("S01 a S14 en el orden del enunciado")
    void casosDelEnunciado() {
        orden("OF-1001", "CC 1019283746", "EJECUTIVA", 15_000_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.valorRetenido").isEqualTo(9_500_000).jsonPath("$.estado").isEqualTo("VIGENTE")
                .jsonPath("$.retenciones[0].cuenta").isEqualTo("2201-0014")
                .jsonPath("$.retenciones[0].estadoDeposito").isEqualTo("PENDIENTE");
        orden("OF-1002", "CC 43872915", "ALIMENTOS", 8_000_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.estado").isEqualTo("CUMPLIDA").jsonPath("$.retenciones.length()").isEqualTo(2);
        orden("OF-1003", "NIT 901448205", "EJECUTIVA", 20_000_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.valorRetenido").isEqualTo(6_750_000);
        for (int vez = 0; vez < 2; vez++) { // S04 y S05
            esperarAbono("AB-501", "1101-0048", 2_400_000, 2_400_000, 0);
        }
        orden("OF-1004", "CC 43872915", "EJECUTIVA", 1_500_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.valorRetenido").isEqualTo(0);
        orden("OF-1005", "CC 43872915", "ALIMENTOS", 9_000_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.valorRetenido").isEqualTo(7_500_000);
        esperarAbono("AB-502", "1101-0035", 2_000_000, 2_000_000, 0);
        esperarAbono("AB-503", "2201-0022", 3_000_000, 3_000_000, 21_500_000);
        orden("OF-1006", "CC 80113254", "EJECUTIVA", 10_000_000).expectStatus().isCreated().expectBody()
                .jsonPath("$.estado").isEqualTo("CUMPLIDA");
        orden("OF-1001", "CC 1019283746", "EJECUTIVA", 18_000_000).expectStatus().isEqualTo(409).expectBody()
                .jsonPath("$.codigo").isEqualTo("OFICIO_EN_CONFLICTO");
        orden("OF-1007", "CC 1098700111", "EJECUTIVA", 5_000_000).expectStatus().isEqualTo(422).expectBody()
                .jsonPath("$.codigo").isEqualTo("CLIENTE_NO_EXISTE");
        esperarAbono("AB-504", "2201-0057", 1_250_000, 0, 55_250_000);
        http.get().uri("/ordenes/OF-1001").header("X-Consumidor", "NUCLEO").exchange().expectStatus().isForbidden();

        esperarOrden("OF-1001", 12_500_000, "VIGENTE");
        esperarOrden("OF-1003", 9_150_000, "VIGENTE");
        esperarOrden("OF-1004", 500_000, "VIGENTE");
        esperarOrden("OF-1005", 9_000_000, "CUMPLIDA");
        orden("OF-1001", "CC 1019283746", "EJECUTIVA", 15_000_000).expectStatus().isOk();
    }

    @Test
    @DisplayName("Abonos simultáneos en dos cuentas de ahorros protegen un solo monto inembargable")
    void dosCuentasALaVez() throws Exception {
        crearCuenta("T-1", "CC 70000001", "AHORROS", 25_000_000);
        crearCuenta("T-2", "CC 70000001", "AHORROS", 24_000_000);
        orden("T-OF-1", "CC 70000001", "EJECUTIVA", 90_000_000).expectStatus().isCreated();
        aLaVez(20, i -> abono("T-AB-" + i, i % 2 == 0 ? "T-1" : "T-2", 100_000).expectStatus().isOk());
        // 49 M + 2 M de abonos = 51 M: se retiene exactamente 1 M.
        assertThat(numero("SELECT sum(saldo_disponible)::bigint FROM cuenta WHERE documento = 'CC 70000001'"))
                .isEqualTo(50_000_000);
        assertThat(numero("SELECT retenido FROM orden WHERE oficio = 'T-OF-1'")).isEqualTo(1_000_000);
    }

    @Test
    @DisplayName("El mismo idAbono enviado a la vez se aplica una sola vez")
    void mismoAbonoALaVez() throws Exception {
        crearCuenta("T-3", "CC 70000002", "CORRIENTE", 0);
        orden("T-OF-2", "CC 70000002", "EJECUTIVA", 300).expectStatus().isCreated();
        aLaVez(10, i -> esperarAbono("T-UNICO", "T-3", 1_000, 300, 700));
        assertThat(numero("SELECT count(*) FROM movimiento WHERE cuenta = 'T-3'")).isEqualTo(2);
        abono("T-UNICO", "T-3", 999).expectStatus().isEqualTo(409);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"idAbono\":\"X\",\"valor\":0}", "{\"idAbono\":\"X\",\"valor\":10.5}",
            "{\"idAbono\":\" \",\"valor\":10}", "no es json"})
    void abonoInvalido(String cuerpo) {
        publicar("NUCLEO", "/cuentas/2201-0057/abonos", cuerpo).expectStatus().isBadRequest();
    }

    @Test
    void ordenInvalidaPermisosYNoEncontrados() {
        orden("X", "CC 80113254", "OTRA", 10).expectStatus().isBadRequest();
        orden("X", "80113254", "EJECUTIVA", 10).expectStatus().isBadRequest();
        publicar("NUCLEO", "/ordenes", "{}").expectStatus().isForbidden();
        publicar("EMBARGOS", "/cuentas/2201-0057/abonos", "{}").expectStatus().isForbidden();
        http.get().uri("/ordenes/X").exchange().expectStatus().isForbidden();
        http.get().uri("/ordenes/NO-ESTA").header("X-Consumidor", "EMBARGOS").exchange().expectStatus().isNotFound();
        abono("X", "0000-0000", 10).expectStatus().isNotFound();
    }

    private void esperarAbono(String id, String cuenta, long valor, long retenido, long saldo) {
        abono(id, cuenta, valor).expectStatus().isOk().expectBody()
                .jsonPath("$.idAbono").isEqualTo(id).jsonPath("$.valor").isEqualTo(valor)
                .jsonPath("$.valorRetenido").isEqualTo(retenido).jsonPath("$.saldoDisponible").isEqualTo(saldo);
    }

    private void esperarOrden(String oficio, long retenido, String estado) {
        http.get().uri("/ordenes/" + oficio).header("X-Consumidor", "EMBARGOS").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.valorRetenido").isEqualTo(retenido).jsonPath("$.estado").isEqualTo(estado);
    }

    private static void aLaVez(int veces, java.util.function.IntConsumer accion) throws Exception {
        try (var hilos = Executors.newFixedThreadPool(veces)) {
            List<Callable<Void>> tareas = IntStream.range(0, veces).<Callable<Void>>mapToObj(i -> () -> {
                accion.accept(i);
                return null;
            }).toList();
            for (var resultado : hilos.invokeAll(tareas)) {
                resultado.get();
            }
        }
    }
}
