package co.banconevado.embargos.dominio;

import static co.banconevado.embargos.dominio.TipoCuentaEnum.AHORROS;
import static co.banconevado.embargos.dominio.TipoCuentaEnum.CORRIENTE;
import static co.banconevado.embargos.dominio.TipoOrdenEnum.ALIMENTOS;
import static co.banconevado.embargos.dominio.TipoOrdenEnum.EJECUTIVA;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReglamentoEmbargosTest {

    private final ReglamentoEmbargos reglamento = new ReglamentoEmbargos(50_000_000);

    private static CuentaRecord cuenta(String numero, TipoCuentaEnum tipo, long saldo) {
        return new CuentaRecord(numero, "CC 1", tipo, saldo);
    }

    private static OrdenRecord orden(long secuencia, String oficio, TipoOrdenEnum tipo, long valor, long retenido) {
        return new OrdenRecord(secuencia, oficio, "CC 1", tipo, valor, retenido, EstadoOrdenEnum.VIGENTE);
    }

    @Test
    @DisplayName("S01: el monto inembargable es uno por cliente, no por cuenta")
    void s01() {
        assertThat(reglamento.alRegistrarOrden(orden(1, "OF-1001", EJECUTIVA, 15_000_000, 0),
                List.of(cuenta("2201-0014", AHORROS, 38_000_000), cuenta("2201-0022", AHORROS, 21_500_000))))
                .containsExactly(new RetencionRecord("OF-1001", "2201-0014", 9_500_000));
    }

    @Test
    @DisplayName("S02: alimentos toma primero la corriente y luego ahorros sin monto inembargable")
    void s02() {
        assertThat(reglamento.alRegistrarOrden(orden(2, "OF-1002", ALIMENTOS, 8_000_000, 0),
                List.of(cuenta("2201-0031", AHORROS, 12_400_000), cuenta("1101-0035", CORRIENTE, 3_100_000))))
                .containsExactly(new RetencionRecord("OF-1002", "1101-0035", 3_100_000),
                        new RetencionRecord("OF-1002", "2201-0031", 4_900_000));
    }

    @Test
    @DisplayName("S03 y S04: la corriente se retiene completa y el abono siguiente también")
    void s03YS04() {
        assertThat(reglamento.alRegistrarOrden(orden(3, "OF-1003", EJECUTIVA, 20_000_000, 0),
                List.of(cuenta("1101-0048", CORRIENTE, 6_750_000))))
                .containsExactly(new RetencionRecord("OF-1003", "1101-0048", 6_750_000));
        assertThat(reglamento.alRecibirAbono("1101-0048", 2_400_000,
                List.of(cuenta("1101-0048", CORRIENTE, 2_400_000)),
                List.of(orden(3, "OF-1003", EJECUTIVA, 20_000_000, 6_750_000))))
                .containsExactly(new RetencionRecord("OF-1003", "1101-0048", 2_400_000));
    }

    @Test
    @DisplayName("S06: ejecutiva no toca ahorros por debajo del monto inembargable")
    void s06() {
        assertThat(reglamento.alRegistrarOrden(orden(4, "OF-1004", EJECUTIVA, 1_500_000, 0),
                List.of(cuenta("2201-0031", AHORROS, 7_500_000), cuenta("1101-0035", CORRIENTE, 0))))
                .isEmpty();
    }

    @Test
    @DisplayName("S08: alimentos va antes que una ejecutiva que llegó primero")
    void s08() {
        assertThat(reglamento.alRecibirAbono("1101-0035", 2_000_000,
                List.of(cuenta("2201-0031", AHORROS, 0), cuenta("1101-0035", CORRIENTE, 2_000_000)),
                List.of(orden(4, "OF-1004", EJECUTIVA, 1_500_000, 0),
                        orden(5, "OF-1005", ALIMENTOS, 9_000_000, 7_500_000))))
                .containsExactly(new RetencionRecord("OF-1005", "1101-0035", 1_500_000),
                        new RetencionRecord("OF-1004", "1101-0035", 500_000));
    }

    @Test
    @DisplayName("S09: el abono en ahorros se compara con la suma de las dos cuentas")
    void s09() {
        assertThat(reglamento.alRecibirAbono("2201-0022", 3_000_000,
                List.of(cuenta("2201-0014", AHORROS, 28_500_000), cuenta("2201-0022", AHORROS, 24_500_000)),
                List.of(orden(1, "OF-1001", EJECUTIVA, 15_000_000, 9_500_000))))
                .containsExactly(new RetencionRecord("OF-1001", "2201-0022", 3_000_000));
    }

    @Test
    @DisplayName("S10 y S13: la orden se cumple y un abono sin órdenes vigentes no retiene")
    void s10YS13() {
        assertThat(reglamento.alRegistrarOrden(orden(6, "OF-1006", EJECUTIVA, 10_000_000, 0),
                List.of(cuenta("2201-0057", AHORROS, 64_000_000))))
                .containsExactly(new RetencionRecord("OF-1006", "2201-0057", 10_000_000));
        assertThat(reglamento.alRecibirAbono("2201-0057", 1_250_000,
                List.of(cuenta("2201-0057", AHORROS, 55_250_000)), List.of())).isEmpty();
    }

    @Test
    @DisplayName("Nunca se retiene más que el abono, aunque el excedente sea mayor")
    void topeDelAbono() {
        assertThat(reglamento.alRecibirAbono("A", 1_000, List.of(cuenta("A", AHORROS, 60_000_000)),
                List.of(orden(1, "O", EJECUTIVA, 9_000_000, 0))))
                .containsExactly(new RetencionRecord("O", "A", 1_000));
    }

    @Test
    @DisplayName("Lo retenido por alimentos en ahorros reduce el excedente de la ejecutiva")
    void alimentosReduceElExcedente() {
        assertThat(reglamento.alRecibirAbono("A", 3_000_000, List.of(cuenta("A", AHORROS, 51_000_000)),
                List.of(orden(1, "EJ", EJECUTIVA, 9_000_000, 0), orden(2, "AL", ALIMENTOS, 400_000, 0))))
                .containsExactly(new RetencionRecord("AL", "A", 400_000), new RetencionRecord("EJ", "A", 600_000));
    }

    @Test
    @DisplayName("Artículo 9: CUMPLIDA solo cuando lo retenido iguala el valor")
    void estado() {
        assertThat(orden(1, "O", EJECUTIVA, 10, 0).retener(9).estado()).isEqualTo(EstadoOrdenEnum.VIGENTE);
        assertThat(orden(1, "O", EJECUTIVA, 10, 4).retener(6).estado()).isEqualTo(EstadoOrdenEnum.CUMPLIDA);
    }
}
