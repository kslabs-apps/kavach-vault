package com.ks.vault.core

/** The SQL of the vault database's migrations, here so a plain JVM test can run it on real SQLite. */
object Migrations {
    /** A random version 4 UUID for each row, written as `UUID.toString()` writes it. */
    private const val UUID_SQL =
        "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || " +
            "substr('89AB', 1 + (random() & 3), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))"

    /** Version 2: sync ids, the change log, login entries and their earlier passwords (D73). */
    val V1_TO_2: List<String> = listOf(
        "ALTER TABLE `items` ADD COLUMN `sync_id` TEXT NOT NULL DEFAULT ''",
        "ALTER TABLE `items` ADD COLUMN `site` TEXT",
        "ALTER TABLE `items` ADD COLUMN `username` TEXT",
        "ALTER TABLE `items` ADD COLUMN `password` TEXT",
        "ALTER TABLE `attachments` ADD COLUMN `sync_id` TEXT NOT NULL DEFAULT ''",
        "UPDATE `items` SET `sync_id` = $UUID_SQL",
        "UPDATE `attachments` SET `sync_id` = $UUID_SQL",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_items_sync_id` ON `items` (`sync_id`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_attachments_sync_id` ON `attachments` (`sync_id`)",
        "CREATE TABLE IF NOT EXISTS `password_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`sync_id` TEXT NOT NULL, `itemId` INTEGER NOT NULL, `password` TEXT NOT NULL, `changedAt` INTEGER NOT NULL, " +
            "FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_password_history_itemId` ON `password_history` (`itemId`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_password_history_sync_id` ON `password_history` (`sync_id`)",
        "CREATE TABLE IF NOT EXISTS `ops` (`op_id` TEXT NOT NULL, `sync_id` TEXT NOT NULL, `type` TEXT NOT NULL, " +
            "`at` INTEGER NOT NULL, PRIMARY KEY(`op_id`))",
    )
}
