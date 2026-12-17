package com.example.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Stable category keys; legacy strings are a projection for older readers, never a delimiter format. */
internal object CategoryMigration : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE categories ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE categories ADD COLUMN sortMode TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE categories ADD COLUMN descending INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE categories SET sortOrder = id")

        db.execSQL("ALTER TABLE favorite_categories RENAME TO legacy_favorite_categories")
        db.execSQL("""CREATE TABLE favorite_categories (
            name TEXT NOT NULL, sortOrder INTEGER NOT NULL, createdAt INTEGER NOT NULL,
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            sortMode TEXT NOT NULL DEFAULT '', descending INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE UNIQUE INDEX index_favorite_categories_name ON favorite_categories(name)")
        db.execSQL("""INSERT INTO favorite_categories(name,sortOrder,createdAt)
            SELECT name,sortOrder,createdAt FROM legacy_favorite_categories
            ORDER BY sortOrder,createdAt,name""")
        db.execSQL("DROP TABLE legacy_favorite_categories")
        db.execSQL("""CREATE TABLE book_categories (
            bookId INTEGER NOT NULL, categoryId INTEGER NOT NULL, PRIMARY KEY(bookId,categoryId),
            FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE,
            FOREIGN KEY(categoryId) REFERENCES categories(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_book_categories_categoryId ON book_categories(categoryId)")
        db.execSQL("""CREATE TABLE favorite_memberships (
            sourceId TEXT NOT NULL, comicId TEXT NOT NULL, categoryId INTEGER NOT NULL,
            PRIMARY KEY(sourceId,comicId,categoryId),
            FOREIGN KEY(sourceId,comicId) REFERENCES favorites(sourceId,comicId) ON DELETE CASCADE,
            FOREIGN KEY(categoryId) REFERENCES favorite_categories(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_favorite_memberships_categoryId ON favorite_memberships(categoryId)")
        db.execSQL("""CREATE TABLE category_preferences (
            board TEXT NOT NULL PRIMARY KEY, preferredId INTEGER NOT NULL, activeId INTEGER NOT NULL,
            showTabs INTEGER NOT NULL, showCounts INTEGER NOT NULL)""")
        // Older databases had no uniqueness constraint on category names. A duplicate could
        // never disambiguate the name on a book. Retain the oldest key and the stricter lock.
        db.execSQL("UPDATE categories SET isProtected=1 WHERE name IN (SELECT name FROM categories WHERE isProtected=1)")
        db.execSQL("DELETE FROM categories WHERE id NOT IN (SELECT MIN(id) FROM categories GROUP BY name)")
        repair(db)
    }

    /** Called inside the same transaction as the import, after remapping local keys. */
    fun repair(db: SupportSQLiteDatabase) {
        db.execSQL("""INSERT INTO categories(name,isProtected,sortOrder)
            SELECT '默认',0,-1 WHERE NOT EXISTS(SELECT 1 FROM categories WHERE name='默认')""")
        db.execSQL("""INSERT OR IGNORE INTO favorite_categories(name,sortOrder,createdAt)
            VALUES('默认',-1,0)""")
        db.execSQL("""INSERT OR IGNORE INTO favorite_categories(name,sortOrder,createdAt)
            SELECT DISTINCT categoryName,2147483647,0 FROM favorites f
            WHERE categoryName NOT IN ('默认','全部','未分类','')
            AND NOT EXISTS(SELECT 1 FROM favorite_memberships l
                WHERE l.sourceId=f.sourceId AND l.comicId=f.comicId)""")
        db.execSQL("DELETE FROM book_categories WHERE categoryId IN (SELECT id FROM categories WHERE name='默认')")
        db.execSQL("DELETE FROM favorite_memberships WHERE categoryId IN (SELECT id FROM favorite_categories WHERE name='默认')")
        db.execSQL("""INSERT OR IGNORE INTO book_categories
            SELECT b.id,c.id FROM books b JOIN categories c ON c.name=b.category
            WHERE c.name!='默认' AND NOT EXISTS(SELECT 1 FROM book_categories l WHERE l.bookId=b.id)""")
        db.execSQL("""INSERT OR IGNORE INTO favorite_memberships
            SELECT f.sourceId,f.comicId,c.id FROM favorites f JOIN favorite_categories c ON c.name=f.categoryName
            WHERE c.name!='默认' AND NOT EXISTS(SELECT 1 FROM favorite_memberships l
                WHERE l.sourceId=f.sourceId AND l.comicId=f.comicId)""")

        // An old split work could contain both a PIN-protected default chapter and a public
        // chapter. Union alone would remove that PIN. Keep an explicit, protected user group
        // only for those mixed works, without forcing a lock onto unrelated public books.
        val mixed = """SELECT sourceId,comicId FROM books b
            LEFT JOIN book_categories l ON b.id=l.bookId WHERE b.contentType='COMIC'
            AND TRIM(b.sourceId)!='' AND TRIM(b.comicId)!=''
            GROUP BY b.sourceId,b.comicId HAVING COUNT(l.categoryId)>0 AND COUNT(*)>COUNT(l.categoryId)"""
        if (db.query("""SELECT 1 FROM categories WHERE name='默认' AND isProtected=1
                AND EXISTS($mixed) LIMIT 1""").use { it.moveToFirst() }) {
            var name = "原默认（受保护）"
            var suffix = 1
            while (db.query("SELECT 1 FROM categories WHERE name=?", arrayOf(name)).use { it.moveToFirst() }) {
                name = "原默认（受保护） " + ++suffix
            }
            db.execSQL("""INSERT INTO categories(name,isProtected,sortOrder)
                SELECT ?,1,COALESCE(MAX(sortOrder),0)+1 FROM categories""", arrayOf(name))
            db.execSQL("""INSERT OR IGNORE INTO book_categories
                SELECT b.id,c.id FROM books b JOIN ($mixed) m ON b.sourceId=m.sourceId AND b.comicId=m.comicId
                JOIN categories c ON c.name=? WHERE b.contentType='COMIC'""", arrayOf(name))
        }
        db.execSQL("""INSERT OR IGNORE INTO book_categories
            SELECT b.id,w.categoryId FROM books b JOIN (
                SELECT DISTINCT x.sourceId,x.comicId,l.categoryId FROM books x
                JOIN book_categories l ON x.id=l.bookId WHERE x.contentType='COMIC'
                AND TRIM(x.sourceId)!='' AND TRIM(x.comicId)!=''
            ) w ON b.sourceId=w.sourceId AND b.comicId=w.comicId WHERE b.contentType='COMIC'""")
        db.execSQL("""UPDATE books SET category=COALESCE((SELECT c.name FROM book_categories l
            JOIN categories c ON c.id=l.categoryId WHERE l.bookId=books.id ORDER BY c.id LIMIT 1),'默认')""")
        db.execSQL("""UPDATE favorites SET categoryName=COALESCE((SELECT c.name FROM favorite_memberships l
            JOIN favorite_categories c ON c.id=l.categoryId
            WHERE l.sourceId=favorites.sourceId AND l.comicId=favorites.comicId ORDER BY c.id LIMIT 1),'默认')""")
        for ((board, table) in listOf("SHELF" to "categories", "FAVORITES" to "favorite_categories")) {
            val choices = "SELECT id FROM $table WHERE name!='默认'"
            db.execSQL("""UPDATE category_preferences SET preferredId=-1
                WHERE board='$board' AND preferredId!=0 AND preferredId NOT IN ($choices)""")
            db.execSQL("""UPDATE category_preferences SET activeId=0
                WHERE board='$board' AND activeId NOT IN ($choices)""")
        }
    }
}
