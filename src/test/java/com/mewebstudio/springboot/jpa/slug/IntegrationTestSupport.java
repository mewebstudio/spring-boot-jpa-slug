package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.util.Arrays;
import java.util.Collections;

import org.hibernate.annotations.Generated;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database, the applications, the entities and the base class that the integration tests share.
 */
public final class IntegrationTestSupport {
    /**
     * Only holds nested types and what they share.
     */
    private IntegrationTestSupport() {
    }

    /**
     * Reads the values of a fixture.
     *
     * @param entity Any entity.
     * @return Its values, or nothing if it does not list any.
     */
    private static List<Object> valuesOf(Object entity) {
        return entity instanceof Valued valued ? valued.values() : List.of();
    }

    /**
     * One PostgreSQL server for the whole test JVM. This is the only place where a test gets a database from.
     *
     * <p>Failsafe gives every integration test class a JVM of its own, so a class never meets the server or a cached
     * application context of another one, and their order does not matter. The server starts when the first application
     * of the JVM asks for the {@link #PROPERTIES}, that is, before its context. No test stops it: Testcontainers removes
     * it when the JVM exits.</p>
     */
    public static final class Postgres {
        /**
         * Connects a Spring application to the server. The schema is created anew for every application.
         */
        public static final Map<String, String> PROPERTIES = start();

        /**
         * Only holds static members.
         */
        private Postgres() {
        }

        /**
         * Starts the server and connects to it once, in the way the applications do. The version is one that is
         * supported for years.
         *
         * <p>Testcontainers reads in the log of the server that it is ready. That does not show whether Docker forwards
         * the port. If it does not, the applications fail with an error about the dialect of Hibernate, which hides the
         * cause.</p>
         *
         * @return The properties that connect to it.
         * @throws IllegalStateException if the server cannot be reached from here.
         */
        private static Map<String, String> start() {
            PostgreSQLContainer container = new PostgreSQLContainer("postgres:17-alpine");
            container.start();
            try {
                DriverManager.getConnection(
                    container.getJdbcUrl(), container.getUsername(), container.getPassword()).close();
            } catch (SQLException e) {
                throw new IllegalStateException("PostgreSQL is ready in container " + container.getContainerId()
                    + ", but cannot be reached at " + container.getJdbcUrl()
                    + ". Check the port forwarding of Docker, and run the tests again", e);
            }
            return Map.of(
                "spring.datasource.url", container.getJdbcUrl(),
                "spring.datasource.username", container.getUsername(),
                "spring.datasource.password", container.getPassword(),
                "spring.jpa.hibernate.ddl-auto", "create",
                "spring.jpa.open-in-view", "false");
        }
    }

    /**
     * Declares a bean method on purpose: Spring then subclasses the class that carries {@link EnableSlug}.
     */
    @Configuration
    @EnableAutoConfiguration
    @EnableSlug
    public static class SlugTestApplication {
        /**
         * Gives the tests a way around Hibernate.
         *
         * @param dataSource The data source of the application.
         * @return The template.
         */
        @Bean
        JdbcTemplate testJdbc(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }
    }

    /**
     * Has two transaction managers and no primary one: the cascade must not depend on picking one.
     */
    @Configuration
    @EnableAutoConfiguration
    @EnableSlug(cascade = true)
    public static class CascadeTestApplication {
        /**
         * Gives the tests a way around Hibernate.
         *
         * @param dataSource The data source of the application.
         * @return The template.
         */
        @Bean
        JdbcTemplate testJdbc(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        /**
         * The transaction manager that the tests use.
         *
         * @param factory The entity manager factory of the application.
         * @return The transaction manager.
         */
        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        /**
         * The one that makes the choice ambiguous.
         *
         * @param dataSource The data source of the application.
         * @return The transaction manager.
         */
        @Bean
        PlatformTransactionManager otherTransactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }
    }

    /**
     * Transliterates Turkish letters. The prefix would show up twice if the library applied the generator twice.
     */
    public static class PrefixSlugGenerator implements ISlugGenerator {
        /**
         * Builds the slug.
         *
         * @param input The source of the slug.
         * @return The slug with its prefix, or null without a source.
         */
        @Override
        public String generate(String input) {
            if (input == null) return null;
            String slug = Normalizer.normalize(input.replace('ı', 'i'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
            return "post-" + slug;
        }
    }

    /**
     * Uses a generator of the application, and the cascade.
     */
    @Configuration
    @EnableAutoConfiguration
    @EnableSlug(generator = PrefixSlugGenerator.class, cascade = true)
    public static class CustomGeneratorTestApplication {
        /**
         * Gives the tests a way around Hibernate.
         *
         * @param dataSource The data source of the application.
         * @return The template.
         */
        @Bean
        JdbcTemplate testJdbc(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }
    }

    /**
     * A fixture whose slug property is called "permalink".
     */
    public interface Permalinked extends ISluggable {
        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        String getPermalink();

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        void setPermalink(String permalink);
    }

    /**
     * A fixture that can tell which values the application has given it. The library only writes slugs, so
     * {@link SlugIntegrationTest#persist} expects these values to be the same after an entity has been persisted.
     */
    public interface Valued {
        /**
         * Lists the values.
         *
         * @return Everything that is neither a slug nor written by the database or by a callback.
         */
        List<Object> values();
    }

    /**
     * Lets the tests read the slug of any entity. The library knows nothing of it: it looks for {@link Slug}.
     */
    public interface Slugged extends ISluggable {
        /**
         * Reads the slug.
         *
         * @return The slug. The entities mark their property with {@link Slug}.
         */
        String getSlug();

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        void setSlug(String slug);
    }

    /**
     * Gets its identifier from the database: there is none until the row has been inserted.
     */
    @MappedSuperclass
    public abstract static class EntityWithUuid {
        /**
         * Issued by the database.
         */
        @Id
        @Generated
        @Column(columnDefinition = "uuid default gen_random_uuid()")
        private UUID id;

        /**
         * For Hibernate.
         */
        protected EntityWithUuid() {
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public UUID getId() {
            return id;
        }
    }

    /**
     * Leaves the mapping of the slug to the entity.
     */
    @MappedSuperclass
    public abstract static class EntityWithSlug extends EntityWithUuid implements Slugged {
        /**
         * For Hibernate.
         */
        protected EntityWithSlug() {
        }
    }

    /**
     * The usual case: the slug is unique on its own.
     */
    @MappedSuperclass
    public abstract static class EntityWithUniqueSlug extends EntityWithSlug {
        /**
         * The slug. Unique, and not empty in the database.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected EntityWithUniqueSlug() {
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
    }

    /**
     * A slug built from one property, and unique on its own.
     */
    @Entity(name = "Post")
    @Table(name = "posts")
    @EntityListeners(SlugListener.class)
    public static class Post extends EntityWithSlug implements Valued {
        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * Not part of the slug: a change of it must leave the slug alone.
         */
        private String note;

        /**
         * For Hibernate.
         */
        protected Post() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Post(String title) {
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         * @param slug  A slug that the application chooses.
         */
        public Post(String title, String slug) {
            this.title = title;
            this.slug = slug;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
         * Reads the note.
         *
         * @return The note.
         */
        public String getNote() {
            return note;
        }

        /**
         * Changes the note.
         *
         * @param note The new value.
         */
        public void setNote(String note) {
            this.note = note;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getNote());
        }
    }

    /**
     * Like {@link Post}, but the application assigns the identifier: inserts wait for the end of the transaction.
     */
    @Entity(name = "AssignedPost")
    @Table(name = "assigned_posts")
    @EntityListeners(SlugListener.class)
    public static class AssignedPost implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected AssignedPost() {
        }

        /**
         * Creates a reference to a stored entity.
         *
         * @param id Assigned by the application.
         */
        public AssignedPost(String id) {
            this.id = id;
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public AssignedPost(String id, String title) {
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
        public AssignedPost(String id, String title, String slug) {
            this.id = id;
            this.title = title;
            this.slug = slug;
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * Like {@link AssignedPost}, but it does something else when it is saved, such as writing a protocol.
     */
    @Entity(name = "NotifyingPost")
    @Table(name = "notifying_posts")
    @EntityListeners(SlugListener.class)
    public static class NotifyingPost implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * What to do when the slug has been generated, but Hibernate has not accepted the entity yet.
         */
        @Transient
        private Runnable beforeInsert = () -> {
        };

        /**
         * For Hibernate.
         */
        protected NotifyingPost() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public NotifyingPost(String id, String title) {
            this.id = id;
            this.title = title;
        }

        /**
         * Sets what to do before the insert.
         *
         * @param beforeInsert The code.
         */
        public void setBeforeInsert(Runnable beforeInsert) {
            this.beforeInsert = beforeInsert;
        }

        /**
         * Runs the code that has been set.
         */
        @PrePersist
        void notifyOthers() {
            beforeInsert.run();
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
            return Arrays.asList(id, title);
        }
    }

    /**
     * An enum as part of a slug.
     */
    public enum EditionFormat {
        /**
         * The only value.
         */
        EBOOK
    }

    /**
     * Built from a text, a number and an enum, some of which can be missing.
     */
    @Entity(name = "Edition")
    @Table(name = "editions")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"title", "number", "format"})
    public static class Edition extends EntityWithUniqueSlug implements Valued {
        /**
         * The first part of the slug.
         */
        private String title;

        /**
         * The second part of the slug.
         */
        private Long number;

        /**
         * The third part of the slug.
         */
        @Enumerated(EnumType.STRING)
        private EditionFormat format;

        /**
         * For Hibernate.
         */
        protected Edition() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Edition(String title) {
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param title  The source of the slug.
         * @param number The second part.
         * @param format The third part.
         */
        public Edition(String title, Long number, EditionFormat format) {
            this.title = title;
            this.number = number;
            this.format = format;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Reads the number.
         *
         * @return The number.
         */
        public Long getNumber() {
            return number;
        }

        /**
         * Reads the format.
         *
         * @return The format.
         */
        public EditionFormat getFormat() {
            return format;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getTitle(), getNumber(), getFormat());
        }
    }

    /**
     * The reference is issued by the database, so it is unknown until the row has been inserted.
     */
    @Entity(name = "Listing")
    @Table(name = "listings")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"title", "referenceNumber"})
    public static class Listing extends EntityWithSlug implements Valued {
        /**
         * The first part of the slug.
         */
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * The second part of the slug, issued by the database.
         */
        @Generated
        @Column(name = "reference_number", columnDefinition = "bigserial", updatable = false)
        private Long referenceNumber;

        /**
         * Not part of the slug: a change of it must leave the slug alone.
         */
        private String note;

        /**
         * For Hibernate.
         */
        protected Listing() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Listing(String title) {
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         * @param slug  A slug that the application chooses.
         */
        public Listing(String title, String slug) {
            this.title = title;
            this.slug = slug;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
         * Reads the reference.
         *
         * @return The reference.
         */
        public Long getReferenceNumber() {
            return referenceNumber;
        }

        /**
         * Reads the note.
         *
         * @return The note.
         */
        public String getNote() {
            return note;
        }

        /**
         * Changes the note.
         *
         * @param note The new value.
         */
        public void setNote(String note) {
            this.note = note;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getNote());
        }
    }

    /**
     * Numeric field-level source.
     */
    @Entity(name = "Ticket")
    @Table(name = "tickets")
    @EntityListeners(SlugListener.class)
    public static class Ticket extends EntityWithUniqueSlug implements Valued {
        /**
         * The source of the slug. It has to be converted to text.
         */
        @SlugSource
        private long number;

        /**
         * For Hibernate.
         */
        protected Ticket() {
        }

        /**
         * Creates a new entity.
         *
         * @param number The source of the slug.
         */
        public Ticket(long number) {
            this.number = number;
        }

        /**
         * Reads the number.
         *
         * @return The number.
         */
        public long getNumber() {
            return number;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getNumber());
        }
    }

    /**
     * The slug is unique per locale only.
     */
    @Entity(name = "Translation")
    @Table(name = "translations",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "slug"}))
    @EntityListeners(SlugListener.class)
    public static class Translation extends EntityWithSlug implements Valued {
        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Translation() {
        }

        /**
         * Creates a new entity.
         *
         * @param locale Part of a unique constraint.
         * @param title  The source of the slug.
         */
        public Translation(String locale, String title) {
            this.locale = locale;
            this.title = title;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLocale(), getTitle());
        }
    }

    /**
     * Has no slug itself. The slugs of other entities are built from its name. Not final, so that Hibernate can hand
     * out lazy proxies for it.
     */
    @Entity(name = "Category")
    @Table(name = "categories")
    public static class Category extends EntityWithUuid implements Valued {
        /**
         * Part of the slugs of dependent entities.
         */
        private String name;

        /**
         * Not part of any slug.
         */
        private String description;

        /**
         * For Hibernate.
         */
        protected Category() {
        }

        /**
         * Creates a new entity.
         *
         * @param name Part of the slugs of dependent entities.
         */
        public Category(String name) {
            this.name = name;
        }

        /**
         * Reads the name.
         *
         * @return The name.
         */
        public String getName() {
            return name;
        }

        /**
         * Changes the name.
         *
         * @param name The new value.
         */
        public void setName(String name) {
            this.name = name;
        }

        /**
         * Reads the description.
         *
         * @return The description.
         */
        public String getDescription() {
            return description;
        }

        /**
         * Changes the description.
         *
         * @param description The new value.
         */
        public void setDescription(String description) {
            this.description = description;
        }

        /**
         * Computed and not mapped, so Hibernate knows nothing about it.
         *
         * @return The name with a suffix.
         */
        public String getLabel() {
            return name + " label";
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getDescription(), getLabel());
        }
    }

    /**
     * Built from a related entity and an own property.
     */
    @Entity(name = "Article")
    @Table(name = "articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class Article extends EntityWithUniqueSlug implements Valued {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * Not part of the slug: a change of it must leave the slug alone.
         */
        private String note;

        /**
         * For Hibernate.
         */
        protected Article() {
        }

        /**
         * Creates a new entity.
         *
         * @param category The related entity that the slug is built from.
         * @param title    The source of the slug.
         */
        public Article(Category category, String title) {
            this.category = category;
            this.title = title;
        }

        /**
         * Reads the category.
         *
         * @return The category.
         */
        public Category getCategory() {
            return category;
        }

        /**
         * Changes the category.
         *
         * @param category The new value.
         */
        public void setCategory(Category category) {
            this.category = category;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
         * Reads the note.
         *
         * @return The note.
         */
        public String getNote() {
            return note;
        }

        /**
         * Changes the note.
         *
         * @param note The new value.
         */
        public void setNote(String note) {
            this.note = note;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * Depends on a related entity and is unique per locale only.
     */
    @Entity(name = "ArticleTranslation")
    @Table(name = "article_translations",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "slug"}))
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class ArticleTranslation extends EntityWithSlug implements Valued {
        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected ArticleTranslation() {
        }

        /**
         * Creates a new entity.
         *
         * @param locale   Part of a unique constraint.
         * @param category The related entity that the slug is built from.
         * @param title    The source of the slug.
         */
        public ArticleTranslation(String locale, Category category, String title) {
            this.locale = locale;
            this.category = category;
            this.title = title;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the category.
         *
         * @return The category.
         */
        public Category getCategory() {
            return category;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLocale(), getCategory(), getTitle());
        }
    }

    /**
     * The column of the slug has another name than its property.
     */
    @Entity(name = "Guide")
    @Table(name = "guides",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "url_slug"}))
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class Guide extends EntityWithSlug implements Valued {
        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * The slug, in a column of another name.
         */
        @Slug
        @Column(name = "url_slug", nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Guide() {
        }

        /**
         * Creates a new entity.
         *
         * @param locale   Part of a unique constraint.
         * @param category The related entity that the slug is built from.
         * @param title    The source of the slug.
         */
        public Guide(String locale, Category category, String title) {
            this.locale = locale;
            this.category = category;
            this.title = title;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the category.
         *
         * @return The category.
         */
        public Category getCategory() {
            return category;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLocale(), getCategory(), getTitle());
        }
    }

    /**
     * Two independent unique constraints that include the slug. The application assigns the id.
     */
    @Entity(name = "Page")
    @Table(name = "pages", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"locale", "slug"}),
        @UniqueConstraint(columnNames = {"tenant", "slug"})
    })
    @EntityListeners(SlugListener.class)
    public static class Page implements Slugged, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * Part of one unique constraint.
         */
        private String locale;

        /**
         * Part of the other unique constraint.
         */
        private String tenant;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Page() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param locale Part of a unique constraint.
         * @param tenant Part of the other unique constraint.
         * @param title  The source of the slug.
         */
        public Page(String id, String locale, String tenant, String title) {
            this.id = id;
            this.locale = locale;
            this.tenant = tenant;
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the tenant.
         *
         * @return The tenant.
         */
        public String getTenant() {
            return tenant;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLocale(), getTenant(), getTitle());
        }
    }

    /**
     * Holds an entity class, whose name in queries is therefore not its simple name.
     */
    public static final class Newsroom {
        /**
         * The table of {@link Dispatch}.
         */
        private static final String DISPATCHES = "dispatches";

        private Newsroom() {
        }

        /**
         * A nested class, whose name in queries is therefore not its simple name.
         */
        @Entity
        @Table(name = Newsroom.DISPATCHES)
        @EntityListeners(SlugListener.class)
        @SlugSource(fields = {"category.name", "title"})
        public static class Dispatch extends EntityWithUuid implements Slugged, Valued {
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
            private String slug;

            /**
             * For Hibernate.
             */
            protected Dispatch() {
            }

            /**
             * Creates a new entity.
             *
             * @param category The first source of the slug.
             * @param title    The second source of the slug.
             */
            public Dispatch(Category category, String title) {
                this.category = category;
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
             * @param slug The slug.
             */
            @Override
            public void setSlug(String slug) {
                this.slug = slug;
            }
        }
    }

    /**
     * An entity with a name of its own in queries.
     */
    @Entity(name = "Memorandum")
    @Table(name = "circulars")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class Circular extends EntityWithUuid implements Slugged, Valued {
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
        private String slug;

        /**
         * For Hibernate.
         */
        protected Circular() {
        }

        /**
         * Creates a new entity.
         *
         * @param category The first source of the slug.
         * @param title    The second source of the slug.
         */
        public Circular(Category category, String title) {
            this.category = category;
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
         * @param slug The slug.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
        }
    }

    /**
     * Like {@link Article}, with optimistic locking.
     */
    @Entity(name = "VersionedArticle")
    @Table(name = "versioned_articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class VersionedArticle extends EntityWithUniqueSlug implements Valued {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * Not part of the slug: a change of it must leave the slug alone.
         */
        private String note;

        /**
         * Incremented by every update, whoever makes it.
         */
        @Version
        private long version;

        /**
         * For Hibernate.
         */
        protected VersionedArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param category The related entity that the slug is built from.
         * @param title    The source of the slug.
         */
        public VersionedArticle(Category category, String title) {
            this.category = category;
            this.title = title;
        }

        /**
         * Reads the category.
         *
         * @return The category.
         */
        public Category getCategory() {
            return category;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Reads the note.
         *
         * @return The note.
         */
        public String getNote() {
            return note;
        }

        /**
         * Changes the note.
         *
         * @param note The new value.
         */
        public void setNote(String note) {
            this.note = note;
        }

        /**
         * Reads the version.
         *
         * @return The version.
         */
        public long getVersion() {
            return version;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getCategory(), getTitle());
        }
    }

    /**
     * Built from a computed property of the related entity.
     */
    @Entity(name = "LabelledArticle")
    @Table(name = "labelled_articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.label", "title"})
    public static class LabelledArticle extends EntityWithUniqueSlug implements Valued {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected LabelledArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param category The related entity that the slug is built from.
         * @param title    The source of the slug.
         */
        public LabelledArticle(Category category, String title) {
            this.category = category;
            this.title = title;
        }

        /**
         * Reads the category.
         *
         * @return The category.
         */
        public Category getCategory() {
            return category;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getCategory(), getTitle());
        }
    }

    /**
     * Built from two related entities of the same type.
     */
    @Entity(name = "Comparison")
    @Table(name = "comparisons")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"first.name", "second.name"})
    public static class Comparison extends EntityWithUniqueSlug implements Valued {
        /**
         * The first part of the slug.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category first;

        /**
         * The second part of the slug, of the same type.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category second;

        /**
         * For Hibernate.
         */
        protected Comparison() {
        }

        /**
         * Creates a new entity.
         *
         * @param first  The first part of the slug.
         * @param second The second part.
         */
        public Comparison(Category first, Category second) {
            this.first = first;
            this.second = second;
        }

        /**
         * Reads the first category.
         *
         * @return The first category.
         */
        public Category getFirst() {
            return first;
        }

        /**
         * Reads the second category.
         *
         * @return The second category.
         */
        public Category getSecond() {
            return second;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getFirst(), getSecond());
        }
    }

    /**
     * Single table: the unique constraint covers all subclasses.
     */
    @Entity(name = "Publication")
    @Table(name = "publications")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @EntityListeners(SlugListener.class)
    public abstract static class Publication implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Publication() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Publication(String id, String title) {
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * One type of {@link Publication}.
     */
    @Entity(name = "Book")
    public static class Book extends Publication {
        /**
         * For Hibernate.
         */
        protected Book() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Book(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another type of {@link Publication}.
     */
    @Entity(name = "Magazine")
    public static class Magazine extends Publication {
        /**
         * For Hibernate.
         */
        protected Magazine() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Magazine(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Single table whose root knows nothing about slugs. The subclasses share the columns, not the properties.
     */
    @Entity(name = "Medium")
    @Table(name = "media",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "slug"}))
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    public abstract static class Medium {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * For Hibernate.
         */
        protected Medium() {
        }

        /**
         * Sets the identifier.
         *
         * @param id Assigned by the application.
         */
        protected Medium(String id) {
            this.id = id;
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }
    }

    /**
     * Maps the slug and its constraint column itself.
     */
    @Entity(name = "Photo")
    @EntityListeners(SlugListener.class)
    public static class Photo extends Medium implements Slugged, Valued {
        /**
         * Part of the unique constraint.
         */
        @Column(name = "locale")
        private String locale;

        /**
         * The source of the slug.
         */
        @SlugSource
        @Column(name = "title")
        private String title;

        /**
         * The slug, in a column that is shared with {@link Video}.
         */
        @Slug
        @Column(name = "slug")
        private String slug;

        /**
         * For Hibernate.
         */
        protected Photo() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param locale Part of the unique constraint.
         * @param title  The source of the slug.
         */
        public Photo(String id, String locale, String title) {
            super(id);
            this.locale = locale;
            this.title = title;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLocale(), getTitle());
        }
    }

    /**
     * Maps the same columns as {@link Photo} through properties of its own.
     */
    @Entity(name = "Video")
    @EntityListeners(SlugListener.class)
    public static class Video extends Medium implements Slugged, Valued {
        /**
         * Part of the unique constraint.
         */
        @Column(name = "locale")
        private String language;

        /**
         * The source of the slug.
         */
        @SlugSource
        @Column(name = "title")
        private String title;

        /**
         * The slug, in a column that is shared with {@link Photo}.
         */
        @Slug
        @Column(name = "slug")
        private String slug;

        /**
         * For Hibernate.
         */
        protected Video() {
        }

        /**
         * Creates a new entity.
         *
         * @param id       Assigned by the application.
         * @param language Part of the unique constraint.
         * @param title    The source of the slug.
         */
        public Video(String id, String language, String title) {
            super(id);
            this.language = language;
            this.title = title;
        }

        /**
         * Reads the language.
         *
         * @return The language.
         */
        public String getLanguage() {
            return language;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Arrays.asList(getLanguage(), getTitle());
        }
    }

    /**
     * Joined tables: the slug and its constraint are in the table of the root.
     */
    @Entity(name = "Vehicle")
    @Table(name = "vehicles")
    @Inheritance(strategy = InheritanceType.JOINED)
    @EntityListeners(SlugListener.class)
    public abstract static class Vehicle implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Vehicle() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Vehicle(String id, String title) {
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * One type of {@link Vehicle}.
     */
    @Entity(name = "Car")
    @Table(name = "cars")
    public static class Car extends Vehicle {
        /**
         * For Hibernate.
         */
        protected Car() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Car(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another type of {@link Vehicle}.
     */
    @Entity(name = "Truck")
    @Table(name = "trucks")
    public static class Truck extends Vehicle {
        /**
         * For Hibernate.
         */
        protected Truck() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Truck(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Table per class: the subclasses inherit the mapping, but each has a table and a constraint of its own.
     */
    @Entity(name = "Document")
    @Table(name = "documents")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    @EntityListeners(SlugListener.class)
    public abstract static class Document implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Document() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Document(String id, String title) {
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * One type of {@link Document}.
     */
    @Entity(name = "Invoice")
    @Table(name = "invoices")
    public static class Invoice extends Document {
        /**
         * For Hibernate.
         */
        protected Invoice() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Invoice(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another type of {@link Document}.
     */
    @Entity(name = "Letter")
    @Table(name = "letters")
    public static class Letter extends Document {
        /**
         * For Hibernate.
         */
        protected Letter() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Letter(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Each entity has a table and a constraint of its own.
     */
    @MappedSuperclass
    @EntityListeners(SlugListener.class)
    public abstract static class Exhibit implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Exhibit() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Exhibit(String id, String title) {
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * One type of {@link Exhibit}.
     */
    @Entity(name = "Painting")
    @Table(name = "paintings")
    public static class Painting extends Exhibit {
        /**
         * For Hibernate.
         */
        protected Painting() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Painting(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another type of {@link Exhibit}.
     */
    @Entity(name = "Sculpture")
    @Table(name = "sculptures")
    public static class Sculpture extends Exhibit {
        /**
         * For Hibernate.
         */
        protected Sculpture() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Sculpture(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Property access: the mapping is on the getters. The slug is unique on its own and per locale.
     */
    @Entity(name = "Leaflet")
    @Table(name = "leaflets",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "slug"}))
    @EntityListeners(SlugListener.class)
    public static class Leaflet implements Slugged, Valued {
        /**
         * Assigned by the application. The annotation on its getter selects property access.
         */
        private String id;

        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug. The annotations on the getter say that it is the slug and unique.
         */
        private String slug;

        /**
         * For Hibernate.
         */
        protected Leaflet() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param locale Part of a unique constraint.
         * @param title  The source of the slug.
         */
        public Leaflet(String id, String locale, String title) {
            this.id = id;
            this.locale = locale;
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Id
        public String getId() {
            return id;
        }

        /**
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Changes the locale.
         *
         * @param locale The new value.
         */
        public void setLocale(String locale) {
            this.locale = locale;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
        @Slug
        @Column(unique = true, nullable = false)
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
            return Arrays.asList(getLocale(), getTitle());
        }
    }

    /**
     * Field access without a getter for the name.
     */
    @Entity(name = "Author")
    @Table(name = "authors")
    public static class Author extends EntityWithUuid implements Valued {
        /**
         * The source of the slug.
         */
        private String name;

        /**
         * For Hibernate.
         */
        protected Author() {
        }

        /**
         * Creates a new entity.
         *
         * @param name The source of the slug.
         */
        public Author(String name) {
            this.name = name;
        }

        /**
         * Changes the name, which cannot be read from outside.
         *
         * @param name The new name.
         */
        public void rename(String name) {
            this.name = name;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(name);
        }
    }

    /**
     * A subclass of an entity that slugs are built from.
     */
    @Entity(name = "GuestAuthor")
    public static class GuestAuthor extends Author {
        /**
         * For Hibernate.
         */
        protected GuestAuthor() {
        }

        /**
         * Creates a new entity.
         *
         * @param name Part of the slugs of dependent entities.
         */
        public GuestAuthor(String name) {
            super(name);
        }
    }

    /**
     * Built from a property of the related entity that has no getter.
     */
    @Entity(name = "Essay")
    @Table(name = "essays")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"author.name", "title"})
    public static class Essay extends EntityWithUniqueSlug implements Valued {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Author author;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected Essay() {
        }

        /**
         * Creates a new entity.
         *
         * @param author The related entity that the slug is built from.
         * @param title  The source of the slug.
         */
        public Essay(Author author, String title) {
            this.author = author;
            this.title = title;
        }

        /**
         * Reads the author.
         *
         * @return The author.
         */
        public Author getAuthor() {
            return author;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getAuthor(), getTitle());
        }
    }

    /**
     * Has a slug itself, and other slugs are built from it.
     */
    @Entity(name = "Section")
    @Table(name = "sections")
    @EntityListeners(SlugListener.class)
    public static class Section extends EntityWithUniqueSlug implements Valued {
        /**
         * The source of the slug, and thereby of the slugs that depend on it.
         */
        @SlugSource
        private String title;

        /**
         * For Hibernate.
         */
        protected Section() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Section(String title) {
            this.title = title;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
        }
    }

    /**
     * Built from the slug of the related entity.
     */
    @Entity(name = "Story")
    @Table(name = "stories")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"section.slug", "title"})
    public static class Story extends EntityWithUniqueSlug implements Valued {
        /**
         * The related entity whose slug is part of this one.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Section section;

        /**
         * The source of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected Story() {
        }

        /**
         * Creates a new entity.
         *
         * @param section The related entity whose slug is part of this one.
         * @param title   The source of the slug.
         */
        public Story(Section section, String title) {
            this.section = section;
            this.title = title;
        }

        /**
         * Reads the section.
         *
         * @return The section.
         */
        public Section getSection() {
            return section;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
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
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getSection(), getTitle());
        }
    }

    /**
     * Has a primitive identifier that the database issues on insert, so it has none yet when its slug is generated.
     */
    @Entity(name = "Memo")
    @Table(name = "memos")
    @EntityListeners(SlugListener.class)
    public static class Memo implements Permalinked, Valued {
        /**
         * Issued by the insert. It is 0 until then, not null.
         */
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private long id;

        /**
         * The source of the slug.
         */
        @SlugSource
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
        protected Memo() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Memo(String title) {
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public long getId() {
            return id;
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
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
     * Table per class, and the parent can be saved as well.
     */
    @Entity(name = "Contract")
    @Table(name = "contracts")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    @EntityListeners(SlugListener.class)
    public static class Contract implements Slugged, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Contract() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Contract(String id, String title) {
            this.id = id;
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
            return Arrays.asList(id, title);
        }
    }

    /**
     * A {@link Contract} with a table and a constraint of its own.
     */
    @Entity(name = "Lease")
    @Table(name = "leases")
    public static class Lease extends Contract {
        /**
         * For Hibernate.
         */
        protected Lease() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Lease(String id, String title) {
            super(id, title);
        }
    }

    /**
     * The slug is unique per amount only.
     */
    @Entity(name = "Tariff")
    @Table(name = "tariffs", uniqueConstraints = @UniqueConstraint(columnNames = {"amount", "slug"}))
    @EntityListeners(SlugListener.class)
    public static class Tariff implements Slugged, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * Part of the unique constraint. The database does not care how many zeros are at its end.
         */
        private BigDecimal amount;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected Tariff() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param amount Part of the unique constraint.
         * @param title  The source of the slug.
         */
        public Tariff(String id, BigDecimal amount, String title) {
            this.id = id;
            this.amount = amount;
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
            return Arrays.asList(id, amount, title);
        }
    }

    /**
     * What the integration tests share: a clean database, transactions and access to stored slugs.
     */
    abstract static class SlugIntegrationTest {
        /**
         * Empties the tables that Hibernate has created, all at once because they refer to each other.
         */
        private static final String TRUNCATE_TABLES = """
            do 'begin
                execute (
                    select ''truncate '' || string_agg(format(''%I'', tablename), '', '')
                    from pg_tables where schemaname = ''public''
                );
            end'
            """;

        /**
         * The factory of the application under test.
         */
        protected final EntityManagerFactory entityManagerFactory;

        /**
         * Reads and changes rows without Hibernate.
         */
        protected final JdbcTemplate jdbc;

        /**
         * Takes part in the current transaction.
         */
        protected final EntityManager entityManager;

        /**
         * Runs code in a transaction, committed at the end unless the code says otherwise.
         */
        protected final TransactionTemplate transaction;

        /**
         * Keeps what the tests work with.
         *
         * @param entityManagerFactory The factory of the application under test.
         * @param jdbc                 Reads and changes rows without Hibernate.
         */
        protected SlugIntegrationTest(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
            this.entityManagerFactory = entityManagerFactory;
            this.jdbc = jdbc;
            this.entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
            this.transaction = new TransactionTemplate(new JpaTransactionManager(entityManagerFactory));
        }

        /**
         * Adds the properties of the database server to the environment of the application. Spring calls it.
         *
         * @param registry Receives the properties.
         */
        @DynamicPropertySource
        static void database(DynamicPropertyRegistry registry) {
            Postgres.PROPERTIES.forEach((name, value) -> registry.add(name, () -> value));
        }

        /**
         * Empties all tables, so that slugs of other tests are not in the way.
         */
        @BeforeEach
        void emptyTables() {
            jdbc.execute(TRUNCATE_TABLES);
        }

        /**
         * Runs code in a transaction and commits it.
         *
         * @param <T>   The type of the result.
         * @param block The code.
         * @return Its result.
         */
        protected <T> T inTransaction(Supplier<T> block) {
            return transaction.execute(status -> block.get());
        }

        /**
         * Runs code without a result in a transaction and commits it.
         *
         * @param block The code.
         */
        protected void inTransaction(Runnable block) {
            transaction.executeWithoutResult(status -> block.run());
        }

        /**
         * Saves a new entity in a transaction of its own, and expects the values of a {@link Valued} one to stay as they
         * were: only its slug may change.
         *
         * @param <T>    The entity type.
         * @param entity The entity.
         * @return The same entity, detached.
         */
        protected <T> T persist(T entity) {
            List<Object> values = valuesOf(entity);
            inTransaction(() -> entityManager.persist(entity));
            assertThat(valuesOf(entity)).as("values of %s", entity.getClass().getSimpleName()).isEqualTo(values);
            return entity;
        }

        /**
         * Changes a stored entity in a transaction of its own.
         *
         * @param <T>    The entity type.
         * @param type   The entity class.
         * @param id     The identifier.
         * @param change Receives the managed entity.
         */
        protected <T> void update(Class<T> type, Object id, Consumer<T> change) {
            inTransaction(() -> change.accept(entityManager.find(type, id)));
        }

        /**
         * Changes the name of a stored category, on which other slugs depend.
         *
         * @param category The category.
         * @param name     The new name.
         */
        protected void rename(Category category, String name) {
            update(Category.class, category.getId(), it -> it.setName(name));
        }

        /**
         * Reads an entity from the database.
         *
         * @param <T>  The entity type.
         * @param type The entity class.
         * @param id   The identifier.
         * @return A new instance with the stored values.
         */
        protected <T> T stored(Class<T> type, Object id) {
            return inTransaction(() -> entityManager.find(type, id));
        }

        /**
         * Reads the slug of an entity from the database.
         *
         * @param entity Any instance of it.
         * @return The stored slug.
         */
        protected String storedSlug(Slugged entity) {
            Object id = entityManagerFactory.getPersistenceUnitUtil().getIdentifier(entity);
            return stored(entity.getClass(), id).getSlug();
        }

        /**
         * Sets the slug of an entity and returns it, for use in expressions.
         *
         * @param <S>    The entity type.
         * @param entity The entity.
         * @param slug   The slug.
         * @return The same entity.
         */
        protected static <S extends Slugged> S withSlug(S entity, String slug) {
            entity.setSlug(slug);
            return entity;
        }

        /**
         * Runs code on another thread, and therefore outside the current transaction.
         *
         * @param block The code.
         */
        protected void elsewhere(Runnable block) {
            try {
                CompletableFuture.runAsync(block).get(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException(e);
            }
        }

        /**
         * Hides the table of the articles from the library while some code runs, so that its queries fail.
         *
         * @param block The code.
         */
        protected void withoutArticles(Runnable block) {
            jdbc.execute("alter table articles rename to hidden_table");
            try {
                block.run();
            } finally {
                jdbc.execute("alter table hidden_table rename to articles");
            }
        }
    }
}
