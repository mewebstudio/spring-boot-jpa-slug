package com.mewebstudio.springboot.jpa.slug;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.mewebstudio.springboot.jpa.slug.PublicContractTest.methodsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves that the former interfaces stay as they are, and that the registry handles both forms of a provider.
 */
// The former interfaces have to stay as they are until they are removed in 1.0.0.
@SuppressWarnings("removal")
class LegacyContractTest {
    @AfterEach
    void unsetProvider() {
        SlugRegistry.setSluggableProvider(null);
    }

    @Test
    @DisplayName("the former interfaces keep their methods and get no others")
    void theFormerInterfacesKeepTheirMethods() {
        assertThat(methodsOf(ISlugSupport.class)).containsExactlyInAnyOrder(
            "abstract java.lang.Object getId()",
            "abstract java.lang.String getSlug()",
            "abstract void setSlug(java.lang.String)"
        );
        assertThat(methodsOf(ISlugProvider.class)).containsExactlyInAnyOrder(
            "abstract java.lang.String generateSlug(java.lang.Object, java.lang.String, java.util.Map)",
            "default java.lang.String generateSlug(java.lang.Object, java.lang.String)"
        );
    }

    @Test
    @DisplayName("the registry returns the provider that was set in the same form")
    void theRegistryReturnsTheSameForm() {
        ISlugProvider former = new FormerProvider();
        SlugRegistry.setSlugProvider(former);
        assertThat(SlugRegistry.getSlugProvider()).isSameAs(former);

        ISluggableProvider current = new NewProvider();
        SlugRegistry.setSluggableProvider(current);
        assertThat(SlugRegistry.getSluggableProvider()).isSameAs(current);
    }

    @Test
    @DisplayName("setting a provider back does not wrap it")
    void settingAProviderBackDoesNotWrapIt() {
        ISlugProvider former = new FormerProvider();
        SlugRegistry.setSlugProvider(former);
        SlugRegistry.setSluggableProvider(SlugRegistry.getSluggableProvider());
        assertThat(SlugRegistry.getSlugProvider()).isSameAs(former);

        ISluggableProvider current = new NewProvider();
        SlugRegistry.setSluggableProvider(current);
        SlugRegistry.setSlugProvider(SlugRegistry.getSlugProvider());
        assertThat(SlugRegistry.getSluggableProvider()).isSameAs(current);
    }

    @Test
    @DisplayName("both forms report a missing provider")
    void bothFormsReportAMissingProvider() {
        SlugRegistry.setSlugProvider(new FormerProvider());
        SlugRegistry.setSlugProvider(null);

        assertThatThrownBy(SlugRegistry::getSlugProvider).isInstanceOf(SlugOperationException.class);
        assertThatThrownBy(SlugRegistry::getSluggableProvider).isInstanceOf(SlugOperationException.class);
    }

    @Test
    @DisplayName("both forms can be asked without values of constraint columns")
    void bothFormsCanBeAskedWithoutConstraintValues() {
        assertThat(new FormerProvider().generateSlug(new Object(), "former")).isEqualTo("former");
        assertThat(new NewProvider().generateSlug(new ISluggable() {
        }, "current")).isEqualTo("current");
    }

    /**
     * A provider of the former form.
     */
    private static final class FormerProvider implements ISlugProvider {
        /**
         * Keeps the slug.
         *
         * @param entity                    Not used.
         * @param slug                      The slug.
         * @param compositeConstraintFields Not used.
         * @return The slug.
         */
        @Override
        public String generateSlug(Object entity, String slug, Map<String, Object> compositeConstraintFields) {
            return slug;
        }
    }

    /**
     * A provider of the new form.
     */
    private static final class NewProvider implements ISluggableProvider {
        /**
         * Keeps the slug.
         *
         * @param entity                    Not used.
         * @param slug                      The slug.
         * @param compositeConstraintFields Not used.
         * @return The slug.
         */
        @Override
        public String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields) {
            return slug;
        }
    }
}
