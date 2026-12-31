package com.mewebstudio.springboot.jpa.slug;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.mapping.UniqueKey;
import org.hibernate.persister.entity.EntityPersister;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * How the slug of one entity type is mapped, taken from Hibernate's own mapping model. That model has the access
 * strategy, the naming strategy and the inheritance strategy already applied, which annotations alone do not tell.
 */
final class SlugMapping {
    /**
     * Reports constraints that the library cannot take into account.
     */
    private static final Log logger = LogFactory.getLog(SlugMapping.class);

    /**
     * The identifier property of entities without a single one. Hibernate understands this name for them, because their
     * identifier consists of several properties.
     */
    private static final String ANY_IDENTIFIER = "id";

    /**
     * The entity class.
     */
    private final Class<?> type;

    /**
     * Whether the library manages the slug. Otherwise, the mapping only serves
     * {@link SlugAutoConfiguration#slugExists}.
     */
    private final boolean isManaged;

    /**
     * Whether anything can generate slugs when an entity of this type is saved.
     */
    private final boolean hasListener;

    /**
     * The name of the property that holds the slug. Queries take it from here.
     */
    private final String property;

    /**
     * The name of the identifier property.
     */
    private final String idProperty;

    /**
     * The column of the slug.
     */
    private final SlugColumn column;

    /**
     * The other columns of each unique constraint. An empty set means that the slug is unique on its own.
     */
    private final List<Set<String>> constraints;

    /**
     * The names of the plain properties in the table of the slug, by column name.
     */
    private final Map<String, String> properties = new LinkedHashMap<>();

    /**
     * Reads the mapping of an entity type that has a slug.
     *
     * @param entity       The mapping model of the entity type.
     * @param slugProperty Its property for the slug, see {@link SlugProperties#find}.
     * @param hasListener  Whether anything can generate slugs when an entity of this type is saved.
     */
    private SlugMapping(PersistentClass entity, Property slugProperty, boolean hasListener) {
        type = entity.getMappedClass();
        isManaged = ISluggable.class.isAssignableFrom(type);
        this.hasListener = hasListener;
        property = slugProperty.getName();
        idProperty = entity.getIdentifierProperty() == null
            ? ANY_IDENTIFIER : entity.getIdentifierProperty().getName();

        Column slugColumn = slugProperty.getColumns().get(0);
        Table table = tableOf(entity, slugProperty);
        column = new SlugColumn(table.getQualifiedTableName().toString(), slugColumn.getName());
        for (Property candidate : entity.getPropertyClosure()) {
            if (candidate.getValue() instanceof BasicValue && candidate.getColumns().size() == 1
                && tableOf(entity, candidate) == table) {
                properties.put(candidate.getColumns().get(0).getName(), candidate.getName());
            }
        }

        List<Set<String>> others = new ArrayList<>();
        for (Table constrained : tablesWithConstraintsOf(entity, table)) {
            for (UniqueKey key : constrained.getUniqueKeys().values()) {
                Set<String> names = key.getColumns().stream().map(Column::getName)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
                if (names.remove(slugColumn.getName())) others.add(names);
            }
        }
        List<Set<String>> columns =
            slugColumn.isUnique() || others.isEmpty() || others.stream().anyMatch(Set::isEmpty)
                ? List.of(Set.of())
                : others.stream().distinct().toList();
        constraints = columns.stream()
            .<Set<String>>map(names -> names.stream().filter(properties::containsKey)
                .collect(Collectors.toCollection(LinkedHashSet::new)))
            .toList();

        Set<String> unmapped = columns.stream().flatMap(Set::stream)
            .filter(name -> !properties.containsKey(name))
            .collect(Collectors.toCollection(LinkedHashSet::new));
        if (isManaged && !unmapped.isEmpty()) {
            logger.warn("The slug of " + type.getName() + " is checked without the columns " + unmapped
                + " of its unique constraints: no plain property is mapped to them. Slugs can get a suffix that they "
                + "do not need.");
        }
    }

    /**
     * Reads the mapping of an entity type, and checks its setup: mistakes show when the application starts, not when
     * the first entity is saved.
     *
     * @param entity           The mapping model of the entity type.
     * @param callbacksEnabled Whether Hibernate calls entity listeners at all.
     * @return The mapping, or null if the entity has no slug that is mapped to a column.
     * @throws SlugOperationException if the entity marks something that cannot hold the slug, or if a piece of the setup
     *                                is missing, see {@link SlugRequirements#check}.
     */
    static SlugMapping of(PersistentClass entity, boolean callbacksEnabled) {
        if (entity.getMappedClass() == null) return null;
        Property slugProperty = SlugProperties.find(entity);
        boolean hasListener = SlugRequirements.check(entity, slugProperty, callbacksEnabled);
        Property property = slugProperty != null ? slugProperty : LegacySlugSupport.findUnmanagedSlugProperty(entity);
        return property == null ? null : new SlugMapping(entity, property, hasListener);
    }

    /**
     * Returns the entity class.
     *
     * @return The class.
     */
    Class<?> type() {
        return type;
    }

    /**
     * Tells whether the library manages the slug.
     *
     * @return True if the entity type is {@link ISluggable}.
     */
    boolean isManaged() {
        return isManaged;
    }

    /**
     * Tells whether anything can generate slugs when an entity of this type is saved.
     *
     * @return True if a listener is called that does or can.
     */
    boolean hasListener() {
        return hasListener;
    }

    /**
     * Returns the name of the property that holds the slug.
     *
     * @return The property name.
     */
    String property() {
        return property;
    }

    /**
     * Returns the name of the identifier property.
     *
     * @return The property name.
     */
    String idProperty() {
        return idProperty;
    }

    /**
     * Returns the column of the slug.
     *
     * @return The column.
     */
    SlugColumn column() {
        return column;
    }

    /**
     * Returns the other columns of each unique constraint of the slug.
     *
     * @return One set of column names per constraint. An empty set means that the slug is unique on its own.
     */
    List<Set<String>> constraints() {
        return constraints;
    }

    /**
     * Finds the property for a column.
     *
     * @param columnName The name of a column in the table of the slug.
     * @return The name of the plain property that is mapped to it, or null if there is none.
     */
    String propertyOf(String columnName) {
        return properties.get(columnName);
    }

    /**
     * Finds a column by its own name or by the one of its property.
     *
     * @param name The name of a column, in any case of letters, or of a property.
     * @return The name of the column, or null if there is none.
     */
    String columnOf(String name) {
        return properties.keySet().stream()
            .filter(it -> it.equalsIgnoreCase(name))
            .findFirst()
            .or(() -> properties.entrySet().stream()
                .filter(it -> it.getValue().equals(name))
                .map(Map.Entry::getKey)
                .findFirst())
            .orElse(null);
    }

    /**
     * Reads the slug from the values that Hibernate has written or loaded, instead of from the entity, which can have
     * others.
     *
     * @param persister The persister of the entity type.
     * @param state     The property values in the order of the persister.
     * @return The slug.
     */
    String slugIn(EntityPersister persister, Object[] state) {
        return (String) state[Arrays.asList(persister.getPropertyNames()).indexOf(property)];
    }

    /**
     * Finds the table that a property is stored in.
     *
     * @param entity   The mapping model of the entity type.
     * @param property A property of the entity.
     * @return The table. With a table per class, inherited properties still refer to the table of the superclass,
     * although the entity has its own.
     */
    private static Table tableOf(PersistentClass entity, Property property) {
        return entity instanceof UnionSubclass ? entity.getTable() : property.getValue().getTable();
    }

    /**
     * Finds the tables whose unique constraints apply to the slug.
     *
     * @param entity    The mapping model of the entity type.
     * @param slugTable The table of the slug.
     * @return Usually that table alone. With a table per class, the constraints of the superclasses are repeated for the
     * entity's own table, but the model has them only once.
     */
    private static List<Table> tablesWithConstraintsOf(PersistentClass entity, Table slugTable) {
        if (!(entity instanceof UnionSubclass)) return List.of(slugTable);
        List<Table> tables = new ArrayList<>();
        for (PersistentClass current = entity; current != null; current = current.getSuperclass()) {
            tables.add(current.getTable());
        }
        return tables;
    }
}
