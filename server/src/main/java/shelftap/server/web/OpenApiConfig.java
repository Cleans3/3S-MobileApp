package shelftap.server.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Header of the generated OpenAPI document that the staff web portal's API page reads (GET /api/docs/openapi.json, ADMIN only).
 * The paths come from the controllers, so the view cannot drift; server/API.md stays the contract. The one server entry is
 * relative, so the document carries no host.
 */
@Configuration
class OpenApiConfig {
    static final String BEARER = "bearerJwt";

    @Bean
    OpenAPI shelfTapOpenApi() {
        String version = OpenApiConfig.class.getPackage().getImplementationVersion(); // null when run from classes (bootRun, tests)
        return new OpenAPI()
                .info(new Info().title("ShelfTap API").version(version == null ? "1" : version))
                .servers(java.util.List.of(new Server().url("/")))
                .components(new Components().addSecuritySchemes(BEARER,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
