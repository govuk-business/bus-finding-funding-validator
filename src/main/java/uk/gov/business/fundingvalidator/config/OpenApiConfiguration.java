package uk.gov.business.fundingvalidator.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.gov.business.fundingvalidator.constants.Roles;

/**
 * The parts of the OpenAPI specification that are not produced from the endpoints. The specification is
 * published at {@code /openapi.json} and shown at {@code /docs}.
 */
@Configuration
public class OpenApiConfiguration {

    /** The name the specification gives to the way a client proves who it is. Endpoints refer to it. */
    public static final String TOKEN_SECURITY_SCHEME = "token";

    private static final String DESCRIPTION = """
            A proof of concept for GOV.UK Business. It is used by the Funding admin, the website where staff load and maintain funding schemes. Ask it to check the address of a page about a funding scheme, and it fetches the page in the background and prepares a draft of the scheme for a person to review. It can also read the pages of the published schemes again, and propose changes to them.

            You need a token. Send it in the `Authorization` header, as the word `Bearer` followed by the token. Tokens are only given to GOV.UK Business services.""";

    @Bean
    public OpenAPI openApi(@Value("${info.app.build-number}") String buildNumber) {
        return new OpenAPI()
                .info(new Info()
                        .title("Funding validator")
                        .version(buildNumber)
                        .summary("Reads a page about a funding scheme and prepares it for a person to review.")
                        .description(DESCRIPTION))
                .components(new Components()
                        .addSecuritySchemes(
                                TOKEN_SECURITY_SCHEME,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description(
                                                "A token given to your service by the GOV.UK Business team, with the "
                                                        + "role " + Roles.READ + " to read, or " + Roles.WRITE
                                                        + " to read and change.")));
    }
}
