package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import com.mewebstudio.springboot.jpa.standalone.SlugMisconfigurationTest.OtherListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.test.context.TestConstructor;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.setupWarningsFor;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that everything that started with 0.1.8 still starts, even if it cannot get slugs. Runs in a Spring Boot
 * context against PostgreSQL, with the cascade enabled.
 */
// What started with 0.1.8 has to start until 1.0.0, even if it cannot get slugs.
@SuppressWarnings("removal")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = CascadeTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class LegacySetupIT extends SlugIntegrationTest {
    /**
     * Offers the check for existing slugs.
     */
    private final SlugAutoConfiguration slugs;

    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     * @param slugs                Offers the check for existing slugs.
     */
    LegacySetupIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc, SlugAutoConfiguration slugs) {
        super(entityManagerFactory, jdbc);
        this.slugs = slugs;
    }

    @Test
    @DisplayName("starts with one warning per entity")
    void startsWithOneWarningPerEntity(CapturedOutput output) {
        String unmarked = "{} uses the deprecated @SlugField, but implements neither ISluggable nor ISlugSupport. As in "
            + "0.1.8, no slug is generated for it. 1.0.0 will reject it: implement ISluggable and mark the property "
            + "for the slug with @Slug, or remove @SlugField";

        assertThat(setupWarningsFor(output, LegacyUnheard.class)).containsExactly(
            "{} implements the deprecated ISlugSupport, but SlugListener is not registered for it. As in 0.1.8, no "
                + "slug is generated for it, and a slug that the application sets is kept. 1.0.0 will reject it: add "
                + "@EntityListeners(SlugListener.class) to the class, or remove the interface if the application "
                + "sets all slugs");
        assertThat(setupWarningsFor(output, LegacyMisheard.class)).containsExactly(
            "{} has a slug, but SlugListener is not registered for it, only [" + OtherListener.class.getName()
                + "]. It gets a slug only if one of them calls SlugListener. To make that explicit, add "
                + "@EntityListeners(SlugListener.class) to the class");
        assertThat(setupWarningsFor(output, LegacyUnmarked.class)).containsExactly(unmarked);
        assertThat(setupWarningsFor(output, LegacyBare.class)).containsExactly(unmarked);
        assertThat(setupWarningsFor(output, LegacyForwarding.class)).containsExactly(
            "{} implements the deprecated ISlugSupport, but its slug is not a persistent property with a column of "
                + "its own. As in 0.1.8, its slugs are generated without checking that they are unique. 1.0.0 will "
                + "reject it: implement ISluggable and mark the persistent property with @Slug");
    }

    @Test
    @DisplayName("generates nothing without the listener, not even in the cascade")
    void generatesNothingWithoutTheListener() {
        Category category = persist(new Category("Tech"));
        persist(new LegacyUnheard("u-1", category, "News"));
        persist(new LegacyUnheard("u-2", category, "News", "tech-news"));

        update(LegacyUnheard.class, "u-1", it -> it.setTitle("Briefs"));
        rename(category, "Science");

        assertThat(Stream.of("u-1", "u-2").map(id -> stored(LegacyUnheard.class, id).getSlug()))
            .containsExactly(null, "tech-news");
    }

    @Test
    @DisplayName("generates nothing with a listener that has nothing to do with slugs")
    void generatesNothingWithAnotherListener() {
        persist(new LegacyMisheard("m-1", "News"));
        persist(new LegacyMisheard("m-2", "News", "my-slug"));

        List.of("m-1", "m-2").forEach(id -> update(LegacyMisheard.class, id, it -> it.setTitle("Briefs")));

        assertThat(Stream.of("m-1", "m-2").map(id -> stored(LegacyMisheard.class, id).getSlug()))
            .containsExactly(null, "my-slug");
    }

    @Test
    @DisplayName("generates nothing without an interface")
    void generatesNothingWithoutAnInterface() {
        persist(new LegacyUnmarked("n-1", "News"));
        persist(new LegacyUnmarked("n-2", "News", "my-slug"));
        persist(new LegacyBare("b-1", "News"));
        persist(new LegacyBare("b-2", "News", "my-slug"));

        List.of("n-1", "n-2").forEach(id -> update(LegacyUnmarked.class, id, it -> it.setTitle("Briefs")));
        List.of("b-1", "b-2").forEach(id -> update(LegacyBare.class, id, it -> it.setTitle("Briefs")));

        assertThat(Stream.of("n-1", "n-2").map(id -> stored(LegacyUnmarked.class, id).getSlug()))
            .containsExactly(null, "my-slug");
        assertThat(Stream.of("b-1", "b-2").map(id -> stored(LegacyBare.class, id).getSlug()))
            .containsExactly(null, "my-slug");
    }

    @Test
    @DisplayName("generates slugs that only the interface knows about, unique or not")
    void generatesSlugsThatOnlyTheInterfaceKnows() {
        persist(new LegacyForwarding("f-1", "Hello World"));
        persist(new LegacyForwarding("f-2", "Hello World"));
        List<String> ids = List.of("f-1", "f-2");
        assertThat(ids.stream().map(id -> stored(LegacyForwarding.class, id).getPermalink()))
            .containsExactly("hello-world", "hello-world");

        ids.forEach(id -> update(LegacyForwarding.class, id, it -> it.setTitle("Goodbye World")));

        assertThat(ids.stream().map(id -> stored(LegacyForwarding.class, id).getPermalink()))
            .containsExactly("goodbye-world", "goodbye-world");
    }

    @Test
    @DisplayName("follows the source with a slug that is not stored")
    void followsTheSourceWithASlugThatIsNotStored() {
        persist(new LegacyTransient("t-1", "Hello World"));

        inTransaction(() -> {
            LegacyTransient entity = entityManager.find(LegacyTransient.class, "t-1");
            List<String> generated = Stream.of("First", "Second").map(title -> {
                entity.setTitle(title);
                entityManager.flush();
                return entity.getSlug();
            }).toList();
            assertThat(generated).containsExactly("first", "second");

            entity.setSlug("my-slug");
            entityManager.flush();
            assertThat(entity.getSlug()).isEqualTo("my-slug");
        });
    }

    @Test
    @DisplayName("finds the slugs of entities that it does not manage")
    void findsTheSlugsOfEntitiesThatItDoesNotManage() {
        persist(new LegacyBare("b-1", "News", "my-slug"));
        persist(new LegacyUnheard("u-1", null, "News", "my-slug"));

        for (Class<?> type : List.of(LegacyBare.class, LegacyUnheard.class)) {
            assertThat(slugs.slugExists(type, "my-slug", null)).isTrue();
            assertThat(slugs.slugExists(type, "free", null)).isFalse();
        }
        assertThat(slugs.slugExists(LegacyBare.class, "my-slug", "b-1")).isFalse();
        assertThat(slugs.slugExists(LegacyBare.class, "my-slug", null, Map.of("title", "Briefs"))).isFalse();
    }

    /**
     * A slug of the former interface, for which no listener is registered.
     */
    @Entity
    @Table(name = "legacy_unheard")
    @SlugField(fields = {"category.name", "title"})
    public static class LegacyUnheard implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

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
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyUnheard() {
        }

        /**
         * Creates a new entity.
         *
         * @param id       Assigned by the application.
         * @param category The first source of the slug.
         * @param title    The source of the slug.
         */
        public LegacyUnheard(String id, Category category, String title) {
            this.id = id;
            this.category = category;
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param id       Assigned by the application.
         * @param category The first source of the slug.
         * @param title    The second source of the slug.
         * @param slug     A slug that the application chooses.
         */
        public LegacyUnheard(String id, Category category, String title, String slug) {
            this(id, category, title);
            this.slug = slug;
        }

        /**
         * Reads the id.
         *
         * @return The id.
         */
        @Override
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
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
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
    }

    /**
     * A slug of the former interface, with a listener that has nothing to do with slugs.
     */
    @Entity
    @Table(name = "legacy_misheard")
    @EntityListeners(OtherListener.class)
    public static class LegacyMisheard implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugField
        private String title;

        /**
         * The slug.
         */
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyMisheard() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public LegacyMisheard(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         * @param slug  A slug that the application chooses.
         */
        public LegacyMisheard(String id, String title, String slug) {
            this(id, title);
            this.slug = slug;
        }

        /**
         * Reads the id.
         *
         * @return The id.
         */
        @Override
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
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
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
    }

    /**
     * The former annotation without an interface.
     */
    @Entity
    @Table(name = "legacy_unmarked")
    @EntityListeners(SlugListener.class)
    public static class LegacyUnmarked implements Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugField
        private String title;

        /**
         * The slug.
         */
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyUnmarked() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public LegacyUnmarked(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         * @param slug  A slug that the application chooses.
         */
        public LegacyUnmarked(String id, String title, String slug) {
            this(id, title);
            this.slug = slug;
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
        public String getSlug() {
            return slug;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(id, title);
        }
    }

    /**
     * The former annotation without an interface and without the listener.
     */
    @Entity
    @Table(name = "legacy_bare")
    public static class LegacyBare implements Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugField
        private String title;

        /**
         * The slug.
         */
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyBare() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public LegacyBare(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         * @param slug  A slug that the application chooses.
         */
        public LegacyBare(String id, String title, String slug) {
            this(id, title);
            this.slug = slug;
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
        public String getSlug() {
            return slug;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(id, title);
        }
    }

    /**
     * The slug of the former interface only forwards to the persistent property.
     */
    @Entity
    @Table(name = "legacy_forwarding")
    @EntityListeners(SlugListener.class)
    public static class LegacyForwarding implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugField
        private String title;

        /**
         * Where the slug is stored.
         */
        @Column(nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected LegacyForwarding() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public LegacyForwarding(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Reads the id.
         *
         * @return The id.
         */
        @Override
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
         * Reads the permalink.
         *
         * @return The permalink.
         */
        public String getPermalink() {
            return permalink;
        }

        /**
         * Reads the slug.
         *
         * @return The stored slug.
         */
        @Override
        @Transient
        public String getSlug() {
            return permalink;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.permalink = slug;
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
    }

    /**
     * A slug that is not stored.
     */
    @Entity
    @Table(name = "legacy_transient")
    @EntityListeners(SlugListener.class)
    public static class LegacyTransient implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugField
        private String title;

        /**
         * Not persistent.
         */
        @Transient
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyTransient() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public LegacyTransient(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Reads the id.
         *
         * @return The id.
         */
        @Override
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
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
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
    }
}
