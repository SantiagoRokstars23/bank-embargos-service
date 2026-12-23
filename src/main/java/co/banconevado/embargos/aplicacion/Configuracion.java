package co.banconevado.embargos.aplicacion;

import co.banconevado.embargos.dominio.ReglamentoEmbargos;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Configuracion {

    @Bean
    ReglamentoEmbargos reglamento(@Value("${embargos.monto-inembargable}") long montoInembargable) {
        return new ReglamentoEmbargos(montoInembargable);
    }
}
