package uk.gov.business.fundingvalidator.config;

import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.PublicAddressResolver;
import uk.gov.business.fundingvalidator.page.SiteClient;

/** Sets up the reader of outside pages, which can connect to nothing but the public internet. */
@Configuration
public class PageReaderConfiguration {

    @Bean
    public SiteClient siteClient(PageProperties properties) {
        return new SiteClient(
                properties.contact(),
                PageLimits.USUAL,
                new PublicAddressResolver(),
                DefaultSchemePortResolver.INSTANCE,
                DefaultClientTlsStrategy.createDefault());
    }

    @Bean
    public PageReader pageReader(SiteClient siteClient) {
        return new PageReader(siteClient, PageLimits.USUAL);
    }
}
