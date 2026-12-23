package co.banconevado.embargos.web;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/** Autoriza por X-Consumidor antes de leer el cuerpo. Toda ruta que no esté aquí se niega. */
@Component
class ConsumidorFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String ruta = exchange.getRequest().getPath().pathWithinApplication().value();
        String consumidor = exchange.getRequest().getHeaders().getFirst("X-Consumidor");
        boolean permitido = ruta.startsWith("/actuator/")
                || (ruta.equals("/ordenes") || ruta.startsWith("/ordenes/")) && "EMBARGOS".equals(consumidor)
                || ruta.startsWith("/cuentas/") && "NUCLEO".equals(consumidor);
        if (permitido) {
            return chain.filter(exchange);
        }
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        return exchange.getResponse().setComplete();
    }
}
