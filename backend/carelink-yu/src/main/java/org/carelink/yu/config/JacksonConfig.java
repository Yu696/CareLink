package org.carelink.yu.config;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer stringifyLongIds() {
        // Boxed Long is reserved for IDs. Page totals remain numeric primitives.
        return builder -> builder.serializerByType(Long.class, ToStringSerializer.instance);
    }
}
