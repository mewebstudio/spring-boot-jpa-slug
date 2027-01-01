package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.EntityWithUuid;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Permalinked;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import org.springframework.test.context.TestConstructor;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.setupWarningsFor;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that a listener of the application can generate slugs by calling {@link SlugListener}. Runs in a Spring Boot
 * context against PostgreSQL, with the cascade enabled.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = CascadeTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SlugDelegationIT extends SlugIntegrationTest {
    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    SlugDelegationIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    /**
     * Reads the stored slug of a handover.
     *
     * @param handover Any instance of it.
     * @return The stored slug.
     */
    private String permalinkOf(Handover handover) {
        return stored(Handover.class, handover.getId()).getPermalink();
    }

    @Test
    @DisplayName("starts with one warning")
    void startsWithOneWarning(CapturedOutput output) {
        assertThat(setupWarningsFor(output, Handover.class)).containsExactly(
            "{} has a slug, but SlugListener is not registered for it, only [" + DelegatingListener.class.getName()
                + "]. It gets a slug only if one of them calls SlugListener. To make that explicit, add "
                + "@EntityListeners(SlugListener.class) to the class");
    }

    @Test
    @DisplayName("generates, updates and cascades")
    void generatesUpdatesAndCascades() {
        Category category = persist(new Category("Tech"));
        List<Handover> handovers =
            List.of(persist(new Handover(category, "News")), persist(new Handover(category, "News")));
        assertThat(handovers.stream().map(this::permalinkOf)).containsExactly("tech-news", "tech-news-2");

        update(Handover.class, handovers.get(0).getId(), it -> it.setTitle("Briefs"));
        rename(category, "Science");

        assertThat(handovers.stream().map(this::permalinkOf)).containsExactly("science-briefs", "science-news");
    }

    /**
     * A listener of the application, which calls the one for slugs.
     */
    public static class DelegatingListener {
        /**
         * Generates the slugs.
         */
        private final SlugListener slugListener;

        /**
         * Creates the listener. Spring calls it.
         *
         * @param entityManagerFactory Provides the factory once it is needed.
         */
        public DelegatingListener(ObjectProvider<EntityManagerFactory> entityManagerFactory) {
            this.slugListener = new SlugListener(entityManagerFactory);
        }

        /**
         * Passes every write on to the listener for slugs.
         *
         * @param entity The entity that is about to be written.
         */
        @PrePersist
        @PreUpdate
        void beforeWrite(Object entity) {
            slugListener.handle(entity);
        }
    }

    /**
     * An entity with the delegating listener, whose slug depends on a category.
     */
    @Entity
    @Table(name = "handovers")
    @EntityListeners(DelegatingListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class Handover extends EntityWithUuid implements Permalinked, Valued {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The second source of the slug.
         */
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Handover() {
        }

        /**
         * Creates a new entity.
         *
         * @param category The first source of the slug.
         * @param title    The second source of the slug.
         */
        public Handover(Category category, String title) {
            this.category = category;
            this.title = title;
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
            return Arrays.asList(category, title);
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
}
