package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that entities that still use {@code @SlugField} behave as before. Runs in a Spring Boot context against
 * PostgreSQL.
 */
// The former annotation has to keep working until it is removed in 1.0.0.
@SuppressWarnings("removal")
@SpringBootTest(classes = CascadeTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class LegacySlugFieldIT extends SlugIntegrationTest {
    /**
     * The former annotation on a property.
     */
    @Entity
    @Table(name = "legacy_brands")
    @EntityListeners(SlugListener.class)
    public static class LegacyBrand implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug, and part of the slugs of its products.
         */
        @SlugField
        private String name;

        /**
         * The slug.
         */
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyBrand() {
        }

        /**
         * Creates a new brand.
         *
         * @param id   Assigned by the application.
         * @param name The source of the slug.
         */
        public LegacyBrand(String id, String name) {
            this.id = id;
            this.name = name;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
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
            return Collections.singletonList(getName());
        }
    }

    /**
     * The former annotation on the class, with a path into a related entity and a separator.
     */
    @Entity
    @Table(name = "legacy_products")
    @EntityListeners(SlugListener.class)
    @SlugField(fields = {"brand.name", "model"}, separator = " by ")
    public static class LegacyProduct implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private LegacyBrand brand;

        /**
         * The second part of the slug.
         */
        private String model;

        /**
         * Without effect: the annotation of the class has priority.
         */
        @SlugField
        private String note;

        /**
         * The slug.
         */
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyProduct() {
        }

        /**
         * Creates a new product.
         *
         * @param id    Assigned by the application.
         * @param brand The related entity that the slug is built from.
         * @param model The second part of the slug.
         */
        public LegacyProduct(String id, LegacyBrand brand, String model) {
            this.id = id;
            this.brand = brand;
            this.model = model;
            this.note = "note";
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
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
         * Reads the brand.
         *
         * @return The brand.
         */
        public LegacyBrand getBrand() {
            return brand;
        }

        /**
         * Reads the model.
         *
         * @return The model.
         */
        public String getModel() {
            return model;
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
            return Arrays.asList(getBrand(), getModel(), getNote());
        }
    }

    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    LegacySlugFieldIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    /**
     * Reads a slug from the database.
     *
     * @param entity Any instance of the entity.
     * @return The stored slug.
     */
    private String storedSlug(LegacyBrand entity) {
        return stored(LegacyBrand.class, entity.getId()).getSlug();
    }

    /**
     * Reads a slug from the database.
     *
     * @param entity Any instance of the entity.
     * @return The stored slug.
     */
    private String storedSlug(LegacyProduct entity) {
        return stored(LegacyProduct.class, entity.getId()).getSlug();
    }

    @Test
    @DisplayName("builds the slug from an annotated property")
    void buildsTheSlugFromAnAnnotatedProperty() {
        LegacyBrand brand = persist(new LegacyBrand("b-1", "Hello World"));
        assertThat(storedSlug(brand)).isEqualTo("hello-world");

        update(LegacyBrand.class, brand.getId(), it -> it.setName("Goodbye World"));

        assertThat(storedSlug(brand)).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("builds the slug from the properties named on the class, and cascades")
    void buildsTheSlugFromThePropertiesNamedOnTheClassAndCascades() {
        LegacyBrand brand = persist(new LegacyBrand("b-1", "Acme"));
        LegacyProduct product = persist(new LegacyProduct("p-1", brand, "Rocket"));
        assertThat(storedSlug(product)).isEqualTo("acme-by-rocket");

        update(LegacyBrand.class, brand.getId(), it -> it.setName("Apex"));

        assertThat(storedSlug(product)).isEqualTo("apex-by-rocket");
    }
}
