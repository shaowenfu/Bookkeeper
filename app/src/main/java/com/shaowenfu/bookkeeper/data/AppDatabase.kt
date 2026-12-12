package com.shaowenfu.bookkeeper.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 表结构每次变化都要：version + 1，并在 MIGRATIONS 里补一条迁移。
 * 绝不使用 fallbackToDestructiveMigration：升级不能丢账本。
 */
@Database(
    entities = [
        RawEvent::class, Tx::class, TxEvent::class, LineItem::class, ServiceEvent::class,
        Feedback::class, ChatMessage::class, MerchantRule::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rawEvents(): RawEventDao
    abstract fun txs(): TxDao
    abstract fun txEvents(): TxEventDao
    abstract fun lineItems(): LineItemDao
    abstract fun serviceEvents(): ServiceEventDao
    abstract fun feedback(): FeedbackDao
    abstract fun chat(): ChatDao
    abstract fun rules(): MerchantRuleDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        /** 0.3.x（v1）→ 0.4.0（v2）：必要性、识别把握、小票指定交易、反馈、对话、商户规则 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tx ADD COLUMN necessity TEXT")
                db.execSQL("ALTER TABLE tx ADD COLUMN confidence REAL")
                db.execSQL("ALTER TABLE raw_event ADD COLUMN target_tx_id INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS feedback (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "created_at INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL, tx_id INTEGER, app_version TEXT)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chat_message (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "created_at INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL, html TEXT, sql TEXT, is_error INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS merchant_rule (merchant TEXT NOT NULL, category TEXT, necessity TEXT, " +
                        "updated_at INTEGER NOT NULL, PRIMARY KEY(merchant))"
                )
            }
        }

        /** 0.5.x（v2）→ 0.6.0（v3）：助手可以提议改账，确认后执行 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_message ADD COLUMN action TEXT")
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, AppDatabase::class.java, "bookkeeper.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
    }
}
