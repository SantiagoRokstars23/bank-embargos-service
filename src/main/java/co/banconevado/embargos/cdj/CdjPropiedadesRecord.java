package co.banconevado.embargos.cdj;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("embargos.cdj")
public record CdjPropiedadesRecord(@NotBlank String url, @NotBlank String apiKey, @NotNull Duration tiempoMaximo,
                             int trabajadores) {

    @Override
    public String toString() {
        return "CdjPropiedades[" + url + "]";
    }
}
