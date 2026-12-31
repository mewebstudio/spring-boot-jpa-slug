package com.mewebstudio.springboot.jpa.slug;

/**
 * The column that holds slugs. Entity types that are mapped to the same column share their slugs.
 *
 * @param table The qualified name of the table.
 * @param name  The name of the column in it.
 */
record SlugColumn(String table, String name) {
}
