package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Value;

import java.beans.Introspector;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides which property of an entity holds its slug, and rejects entities whose choice cannot work.
 */
final class SlugProperties {
    /**
     * Only holds static members.
     */
    private SlugProperties() {
    }

    /**
     * Finds the property that holds the slug: the one marked with {@link Slug}, otherwise the one of the former
     * interface. This is the only place that decides about it.
     *
     * @param entity The mapping model of the entity type.
     * @return The property, or null if there is none that is mapped to a column.
     * @throws SlugOperationException if {@link Slug} marks something that cannot hold the slug.
     */
    static Property find(PersistentClass entity) {
        Class<?> type = entity.getMappedClass();
        if (type == null) return null;

        List<Property> properties = entity.getPropertyClosure();
        List<Property> withIdentifier = new ArrayList<>(properties);
        if (entity.getIdentifierProperty() != null) withIdentifier.add(entity.getIdentifierProperty());
        rejectSlugInEmbeddedObjects(type, withIdentifier);

        Set<String> names = slugNamesIn(type);
        String formerName = LegacySlugSupport.slugPropertyOf(type);
        if (names.isEmpty()) {
            return formerName == null ? null : columnProperty(properties, formerName);
        }
        if (names.size() > 1) {
            throw new SlugOperationException(type.getName() + " has more than one property marked with @Slug: "
                + names.stream().sorted().toList());
        }

        String name = names.iterator().next();
        Property property = columnProperty(properties, name);
        if (property == null) {
            throw new SlugOperationException("@Slug on '" + name + "' of " + type.getName() + " is not possible: "
                + "it is not a persistent property with a column of its own, or it is the identifier");
        }
        Class<?> valueType = property.getType().getReturnedClass();
        if (valueType != String.class) {
            throw new SlugOperationException("@Slug on '" + name + "' of " + type.getName()
                + " is not possible: it has to be a String, but is a " + valueType.getName());
        }
        if (formerName != null && !name.equals(formerName)
            && properties.stream().anyMatch(it -> it.getName().equals(formerName))) {
            throw new SlugOperationException(type.getName() + " has two properties for its slug: '" + name
                + "' is marked with @Slug, and '" + formerName + "' of ISlugSupport is persistent as well");
        }
        return property;
    }

    /**
     * Finds a property that is stored in one column.
     *
     * @param properties The properties of an entity.
     * @param name       The name of the property.
     * @return The property, or null if there is none with this name and one column.
     */
    private static Property columnProperty(List<Property> properties, String name) {
        return properties.stream()
            .filter(it -> it.getName().equals(name) && singleColumn(it) != null)
            .findFirst()
            .orElse(null);
    }

    /**
     * Finds the column of a property. Something that the database computes with a formula is not a column. This is the
     * only safe way to ask: {@code Property.getColumns()} fails if there is a formula.
     *
     * @param property A property of an entity.
     * @return The column, or null if there is none, or more than one.
     */
    static Column singleColumn(Property property) {
        List<Selectable> selectables = property.getSelectables();
        return selectables.size() == 1 && selectables.get(0) instanceof Column column ? column : null;
    }

    /**
     * Finds the properties that are marked with {@link Slug}. Superclasses count whether they are mapped or not, and so
     * do fields and getters, whatever the access strategy is.
     *
     * @param type The class of an entity or of an embedded object.
     * @return The names of the properties. A property that is marked twice, on its field and on its getter, is one
     * property.
     */
    static Set<String> slugNamesIn(Class<?> type) {
        Set<String> names = new LinkedHashSet<>();
        for (Class<?> declaring = type; declaring != null; declaring = declaring.getSuperclass()) {
            for (Field field : declaring.getDeclaredFields()) {
                if (field.isAnnotationPresent(Slug.class)) names.add(field.getName());
            }
            for (Method method : declaring.getDeclaredMethods()) {
                if (method.isAnnotationPresent(Slug.class)) names.add(propertyNameOf(method.getName()));
            }
        }
        return names;
    }

    /**
     * Derives the name of a property from the one of its getter, as JavaBeans and Hibernate do.
     *
     * @param getter The name of the method.
     * @return The name of the property.
     */
    private static String propertyNameOf(String getter) {
        String name = getter.startsWith("get") ? getter.substring(3) : getter;
        return Introspector.decapitalize(name.startsWith("is") ? name.substring(2) : name);
    }

    /**
     * Rejects {@link Slug} in the embedded objects of an entity, at any depth. It would have no effect there, and nobody
     * would notice.
     *
     * @param entity     The entity class, for the message.
     * @param properties The properties to look into.
     * @throws SlugOperationException if the class of an embedded object marks a property with {@link Slug}.
     */
    private static void rejectSlugInEmbeddedObjects(Class<?> entity, List<Property> properties) {
        for (Property property : properties) {
            Value value = property.getValue();
            Value element = value instanceof Collection collection ? collection.getElement() : value;
            // With an @IdClass, Hibernate treats the entity itself as a component that holds the identifier
            if (!(element instanceof Component component) || component.isDynamic()
                || component.getComponentClass() == entity) {
                continue;
            }
            Set<String> names = slugNamesIn(component.getComponentClass());
            if (!names.isEmpty()) {
                throw new SlugOperationException("@Slug on " + names + " of " + component.getComponentClass().getName()
                    + " is not possible: " + entity.getName()
                    + " has to declare its slug itself, not in an embedded object");
            }
            rejectSlugInEmbeddedObjects(entity, component.getProperties());
        }
    }
}
