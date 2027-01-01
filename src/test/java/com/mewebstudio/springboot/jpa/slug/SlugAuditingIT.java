package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Permalinked;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;

import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import org.springframework.test.context.TestConstructor;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.setupWarningsFor;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that slugs work next to the auditing of Spring Data. Runs in a Spring Boot context against PostgreSQL.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = SlugAuditingIT.AuditingTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SlugAuditingIT extends SlugIntegrationTest {
    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    SlugAuditingIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    @Test
    @DisplayName("warns only about the entity without the listener, and names only the listener of the application")
    void warnsOnlyAboutTheEntityWithoutTheListener(CapturedOutput output) {
        assertThat(setupWarningsFor(output, AuditedNote.class)).isEmpty();
        assertThat(setupWarningsFor(output, AuditedHandover.class)).containsExactly(
            "{} has a slug, but SlugListener is not registered for it, only ["
                + SlugDelegationIT.DelegatingListener.class.getName() + "]. It gets a slug only if one of them calls "
                + "SlugListener. To make that explicit, add @EntityListeners(SlugListener.class) to the class");
    }

    @Test
    @DisplayName("audits and generates slugs, directly and through another listener")
    void auditsAndGeneratesSlugs() {
        List<Audited> entities = List.of(
            new AuditedNote("n-1", "Hello World"),
            new AuditedNote("n-2", "Hello World"),
            new AuditedHandover("h-1", "Hello World"),
            new AuditedHandover("h-2", "Hello World"));
        entities.forEach(this::persist);

        List<Audited> saved = entities.stream().<Audited>map(it -> stored(it.getClass(), it.getId())).toList();
        assertThat(saved).allSatisfy(it -> assertThat(it.getCreatedAt()).isNotNull());
        assertThat(saved.stream().map(Audited::getPermalink))
            .containsExactly("hello-world", "hello-world-2", "hello-world", "hello-world-2");

        update(AuditedHandover.class, "h-1", it -> it.setTitle("Goodbye World"));
        assertThat(stored(AuditedHandover.class, "h-1").getPermalink()).isEqualTo("goodbye-world");
    }

    /**
     * What the audited entities share.
     */
    @MappedSuperclass
    @EntityListeners(AuditingEntityListener.class)
    public abstract static class Audited implements Permalinked, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * Set by the auditing.
         */
        @CreatedDate
        private Instant createdAt;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Audited() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Audited(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public String getId() {
            return id;
        }

        /**
         * Changes the title.
         *
         * @param title The new value.
         */
        public void setTitle(String title) {
            this.title = title;
        }

        /**
         * Reads when the entity was created.
         *
         * @return The time.
         */
        public Instant getCreatedAt() {
            return createdAt;
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(title);
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * Has both listeners.
     */
    @Entity
    @Table(name = "audited_notes")
    @EntityListeners(SlugListener.class)
    public static class AuditedNote extends Audited {
        /**
         * For Hibernate.
         */
        protected AuditedNote() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public AuditedNote(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Has a listener of the application that calls the one for slugs.
     */
    @Entity
    @Table(name = "audited_handovers")
    @EntityListeners(SlugDelegationIT.DelegatingListener.class)
    public static class AuditedHandover extends Audited {
        /**
         * For Hibernate.
         */
        protected AuditedHandover() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public AuditedHandover(String id, String title) {
            super(id, title);
        }
    }

    /**
     * An application that uses the auditing of Spring Data next to the slugs.
     */
    @Configuration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EnableSlug
    public static class AuditingTestApplication {
        /**
         * Reads and changes rows without Hibernate.
         *
         * @param dataSource The database.
         * @return The template.
         */
        @Bean
        JdbcTemplate testJdbc(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }
    }
}
