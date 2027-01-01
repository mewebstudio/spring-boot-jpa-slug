package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Article;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CustomGeneratorTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Post;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.stream.Stream;

import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that a generator registered by the application decides what a slug looks like and what counts as generated.
 * Runs in a Spring Boot context against PostgreSQL.
 */
@SpringBootTest(classes = CustomGeneratorTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class CustomGeneratorIT extends SlugIntegrationTest {
    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    CustomGeneratorIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    @Test
    @DisplayName("applies the generator exactly once")
    void appliesTheGeneratorExactlyOnce() {
        List<Post> posts = List.of(persist(new Post("Şarj Cihazları")), persist(new Post("Şarj Cihazları")));

        assertThat(posts.stream().map(this::storedSlug))
            .containsExactly("post-sarj-cihazlari", "post-sarj-cihazlari-2");
    }

    @Test
    @DisplayName("recognizes slugs of the generator when the source changes")
    void recognizesSlugsOfTheGeneratorWhenTheSourceChanges() {
        Post generated = persist(new Post("Şarj Cihazları"));
        Post suffixed = persist(new Post("Şarj Cihazları"));
        Post manual = persist(new Post("Şarj Cihazları", "sarj-cihazlari"));

        update(Post.class, generated.getId(), it -> it.setTitle("Telefon Kılıfı"));
        update(Post.class, suffixed.getId(), it -> it.setTitle("Kablo"));
        update(Post.class, manual.getId(), it -> it.setTitle("Kablo"));

        assertThat(Stream.of(generated, suffixed, manual).map(this::storedSlug))
            .containsExactly("post-telefon-kilifi", "post-kablo", "sarj-cihazlari");
    }

    @Test
    @DisplayName("recognizes slugs of the generator in cascade updates")
    void recognizesSlugsOfTheGeneratorInCascadeUpdates() {
        Category category = persist(new Category("Çevre"));
        Article generated = persist(new Article(category, "Haber"));
        Article manual = persist(withSlug(new Article(category, "Haber"), "cevre-haber"));

        rename(category, "Işık");

        assertThat(Stream.of(generated, manual).map(this::storedSlug))
            .containsExactly("post-isik-haber", "cevre-haber");
    }
}
