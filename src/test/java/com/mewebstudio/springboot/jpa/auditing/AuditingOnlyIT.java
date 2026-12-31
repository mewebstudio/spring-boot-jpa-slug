package com.mewebstudio.springboot.jpa.auditing;

import com.mewebstudio.springboot.jpa.slug.EnableSlug;
import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Postgres;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugOperationException;
import com.mewebstudio.springboot.jpa.slug.SlugSource;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves that the listener of Spring Data cannot stand in for the one for slugs. Runs a Spring Boot application against
 * PostgreSQL. Its own package keeps its entity away from the other applications.
 */
class AuditingOnlyIT {
    @Test
    @DisplayName("an application with auditing does not start without the listener for slugs")
    void doesNotStartWithoutTheListener() {
        SpringApplicationBuilder application = new SpringApplicationBuilder(AuditingOnlyApplication.class)
            .web(WebApplicationType.NONE)
            .properties(Postgres.PROPERTIES.entrySet().stream()
                .map(it -> it.getKey() + "=" + it.getValue())
                .toArray(String[]::new));

        assertThatThrownBy(() -> application.run().close()).satisfies(error -> {
            Throwable root = error;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertThat(root)
                .isInstanceOf(SlugOperationException.class)
                .hasMessage(AuditedOnly.class.getName() + " implements ISluggable, but SlugListener is not registered "
                    + "for it: add @EntityListeners(SlugListener.class) to the class");
        });
    }

    /** An application with auditing. */
    @Configuration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EnableSlug
    static class AuditingOnlyApplication {
    }

    /** Has a slug, but only the listener of the auditing. */
    @Entity
    @EntityListeners(AuditingEntityListener.class)
    public static class AuditedOnly implements ISluggable {
        /** Assigned by the application. */
        @Id
        private String id;

        /** The source of the slug. */
        @SlugSource
        private String title;

        /** The slug. */
        @Slug
        private String permalink;

        /** Set by the auditing. */
        @CreatedDate
        private Instant createdAt;
    }
}
