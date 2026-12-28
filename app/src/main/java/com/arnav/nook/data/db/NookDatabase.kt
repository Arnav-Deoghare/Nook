package com.arnav.nook.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.arnav.nook.crypto.KeyVault
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [IdentityEntity::class, PeerEntity::class, MessageEntity::class, OutboxEntity::class],
    version = 7,
    exportSchema = false,
)
abstract class NookDatabase : RoomDatabase() {
    abstract fun identityDao(): IdentityDao
    abstract fun peerDao(): PeerDao
    abstract fun messageDao(): MessageDao
    abstract fun outboxDao(): OutboxDao

    companion object {
        const val NAME = "nook.db"
        /** Must match the version in @Database above. Backups from a higher version are refused. */
        const val VERSION = 7

        /** Version 3 adds photos. Existing chats and pairing are kept. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val columns = listOf(
                    "isPhoto INTEGER NOT NULL DEFAULT 0",
                    "viewOnce INTEGER NOT NULL DEFAULT 0",
                    "opened INTEGER NOT NULL DEFAULT 0",
                    "mediaState INTEGER NOT NULL DEFAULT 0",
                    "mediaUrl TEXT",
                    "mediaKey BLOB",
                    "mediaHash TEXT",
                    "mediaFile TEXT",
                    "mediaWidth INTEGER NOT NULL DEFAULT 0",
                    "mediaHeight INTEGER NOT NULL DEFAULT 0",
                    "thumb BLOB",
                    "mediaError TEXT",
                )
                for (c in columns) db.execSQL("ALTER TABLE messages ADD COLUMN $c")
            }
        }

        /** Version 4 adds voice notes, video, files and message-info times. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val columns = listOf(
                    "mediaKind INTEGER NOT NULL DEFAULT 0",
                    "mediaName TEXT",
                    "mediaMime TEXT",
                    "mediaSize INTEGER NOT NULL DEFAULT 0",
                    "mediaDuration INTEGER NOT NULL DEFAULT 0",
                    "waveform BLOB",
                    "postedAt INTEGER",
                    "seenAt INTEGER",
                    "readAt INTEGER",
                )
                for (c in columns) db.execSQL("ALTER TABLE messages ADD COLUMN $c")
                db.execSQL("UPDATE messages SET mediaKind = 1 WHERE isPhoto = 1")
            }
        }

        /** Version 5 adds photo stacks. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN stackId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN stackIndex INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Version 6 keeps envelopes the laptop relay took until the other phone confirms them. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE outbox ADD COLUMN laptopAt INTEGER")
            }
        }

        /** Version 7 adds delivery receipts for messages sent through the main relay. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN deliveredAt INTEGER")
                db.execSQL("ALTER TABLE outbox ADD COLUMN relayAt INTEGER")
            }
        }

        /** Opens the database encrypted with SQLCipher (AES-256), using the Keystore-protected passphrase. */
        fun open(context: Context): NookDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = KeyVault.databasePassphrase(context)
            return Room.databaseBuilder(context, NookDatabase::class.java, NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                // Version 1 was a test build only. Every later change comes with a real Migration.
                .fallbackToDestructiveMigrationFrom(1)
                .build()
        }
    }
}
