package shelftap.server.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import shelftap.server.security.PublicRoutes;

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

    /** Routes the security chain leaves open (PublicRoutes) get an empty security list, which OpenAPI reads as "no login". */
    @Bean
    OpenApiCustomizer publicRoutesNeedNoLogin() {
        return openApi -> openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            if (PublicRoutes.matches(method.name(), path)) {
                operation.setSecurity(java.util.List.of());
            }
        }));
    }
}
