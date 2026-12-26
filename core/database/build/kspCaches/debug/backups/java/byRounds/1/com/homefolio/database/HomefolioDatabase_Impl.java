package com.homefolio.database;

import androidx.annotation.NonNull;
import androidx.room.DatabaseConfiguration;
import androidx.room.InvalidationTracker;
import androidx.room.RoomDatabase;
import androidx.room.RoomOpenHelper;
import androidx.room.migration.AutoMigrationSpec;
import androidx.room.migration.Migration;
import androidx.room.util.DBUtil;
import androidx.room.util.TableInfo;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.sqlite.db.SupportSQLiteOpenHelper;
import java.lang.Class;
import java.lang.Override;
import java.lang.String;
import java.lang.SuppressWarnings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Generated;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class HomefolioDatabase_Impl extends HomefolioDatabase {
  private volatile PersonDao _personDao;

  private volatile AccountDao _accountDao;

  private volatile InstrumentDao _instrumentDao;

  private volatile LedgerEventDao _ledgerEventDao;

  private volatile PriceDao _priceDao;

  private volatile RequestLogDao _requestLogDao;

  private volatile ImportDao _importDao;

  private volatile SettingsDao _settingsDao;

  @Override
  @NonNull
  protected SupportSQLiteOpenHelper createOpenHelper(@NonNull final DatabaseConfiguration config) {
    final SupportSQLiteOpenHelper.Callback _openCallback = new RoomOpenHelper(config, new RoomOpenHelper.Delegate(1) {
      @Override
      public void createAllTables(@NonNull final SupportSQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `people` (`id` TEXT NOT NULL, `display_name` TEXT NOT NULL, `pan_masked` TEXT, `relationship` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `archived_at` INTEGER, PRIMARY KEY(`id`))");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_pan_masked` ON `people` (`pan_masked`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `accounts` (`id` TEXT NOT NULL, `person_id` TEXT NOT NULL, `type` TEXT NOT NULL, `label` TEXT NOT NULL, `institution` TEXT, `identifier_masked` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `archived_at` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`person_id`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_person_id` ON `accounts` (`person_id`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `instruments` (`id` TEXT NOT NULL, `asset_class` TEXT NOT NULL, `name` TEXT NOT NULL, `isin` TEXT, `scheme_code` TEXT, `symbol` TEXT, `currency` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_instruments_isin` ON `instruments` (`isin`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_instruments_asset_class_scheme_code` ON `instruments` (`asset_class`, `scheme_code`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_instruments_asset_class_symbol` ON `instruments` (`asset_class`, `symbol`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `ledger_events` (`id` TEXT NOT NULL, `type` TEXT NOT NULL, `account_id` TEXT NOT NULL, `instrument_id` TEXT NOT NULL, `person_id` TEXT, `business_date` TEXT, `recorded_at` INTEGER NOT NULL, `dedup_key` TEXT, `occurrence_index` INTEGER NOT NULL, `source` TEXT NOT NULL, `quality_state` TEXT NOT NULL, `quality_reasons` TEXT NOT NULL, `import_id` TEXT, `reversal_of` TEXT, `reversal_reason` TEXT, `quantity` TEXT, `price_per_unit` TEXT, `total_cost` TEXT, `total_proceeds` TEXT, `fees` TEXT, `amount` TEXT, `quantity_held` TEXT, `cost_per_unit` TEXT, `acquired_date` TEXT, `ratio_numerator` INTEGER, `ratio_denominator` INTEGER, `from_account_id` TEXT, `to_account_id` TEXT, `description` TEXT, `currency` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`instrument_id`) REFERENCES `instruments`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`person_id`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`import_id`) REFERENCES `imports`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`reversal_of`) REFERENCES `ledger_events`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`from_account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`to_account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ledger_events_dedup_key_occurrence_index` ON `ledger_events` (`dedup_key`, `occurrence_index`)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ledger_events_reversal_of` ON `ledger_events` (`reversal_of`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_account_id` ON `ledger_events` (`account_id`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_instrument_id_business_date` ON `ledger_events` (`instrument_id`, `business_date`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_person_id_business_date` ON `ledger_events` (`person_id`, `business_date`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_business_date` ON `ledger_events` (`business_date`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_import_id` ON `ledger_events` (`import_id`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_events_recorded_at` ON `ledger_events` (`recorded_at`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `prices` (`instrument_id` TEXT NOT NULL, `source` TEXT NOT NULL, `as_of` TEXT NOT NULL, `price` TEXT NOT NULL, `fetched_at` INTEGER NOT NULL, `feed_instrument_key` TEXT NOT NULL, `currency` TEXT NOT NULL, PRIMARY KEY(`instrument_id`, `source`, `as_of`), FOREIGN KEY(`instrument_id`) REFERENCES `instruments`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_prices_instrument_id_as_of` ON `prices` (`instrument_id`, `as_of`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_prices_as_of` ON `prices` (`as_of`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `request_log` (`id` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `source` TEXT NOT NULL, `purpose` TEXT NOT NULL, `identifiers_sent` TEXT NOT NULL, `response_bytes` INTEGER NOT NULL, `outcome` TEXT NOT NULL, `http_status` INTEGER, PRIMARY KEY(`id`))");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_request_log_timestamp` ON `request_log` (`timestamp`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_request_log_source_timestamp` ON `request_log` (`source`, `timestamp`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `imports` (`id` TEXT NOT NULL, `source_kind` TEXT NOT NULL, `file_name_sanitised` TEXT, `file_hash` TEXT, `pan_masked` TEXT, `person_id` TEXT, `period_start` TEXT, `period_end` TEXT, `status` TEXT NOT NULL, `committed_at` INTEGER NOT NULL, `undone_at` INTEGER, `total_rows` INTEGER NOT NULL, `new_count` INTEGER NOT NULL, `duplicate_count` INTEGER NOT NULL, `conflict_count` INTEGER NOT NULL, `skipped_rows` INTEGER NOT NULL, `warnings` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`person_id`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_imports_committed_at` ON `imports` (`committed_at`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_imports_person_id` ON `imports` (`person_id`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_imports_file_hash` ON `imports` (`file_hash`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `import_items` (`id` TEXT NOT NULL, `import_id` TEXT NOT NULL, `event_id` TEXT, `classification` TEXT NOT NULL, `source_row` INTEGER, `external_id` TEXT, `dedup_key` TEXT, `occurrence_index` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`import_id`) REFERENCES `imports`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`event_id`) REFERENCES `ledger_events`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_import_items_import_id` ON `import_items` (`import_id`)");
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_import_items_event_id` ON `import_items` (`event_id`)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_import_items_import_id_source_row` ON `import_items` (`import_id`, `source_row`)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `settings` (`id` INTEGER NOT NULL, `feed_consent_state` TEXT NOT NULL, `feed_consent_decided_at` INTEGER, `app_lock_method` TEXT NOT NULL, `auto_lock_seconds` INTEGER NOT NULL, `hide_in_recents` INTEGER NOT NULL, `mask_amounts_while_locked` INTEGER NOT NULL, `ledger_version` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `feed_source_toggles` (`source` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`source`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)");
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '770100b97d74bd783f1ee7e075673043')");
      }

      @Override
      public void dropAllTables(@NonNull final SupportSQLiteDatabase db) {
        db.execSQL("DROP TABLE IF EXISTS `people`");
        db.execSQL("DROP TABLE IF EXISTS `accounts`");
        db.execSQL("DROP TABLE IF EXISTS `instruments`");
        db.execSQL("DROP TABLE IF EXISTS `ledger_events`");
        db.execSQL("DROP TABLE IF EXISTS `prices`");
        db.execSQL("DROP TABLE IF EXISTS `request_log`");
        db.execSQL("DROP TABLE IF EXISTS `imports`");
        db.execSQL("DROP TABLE IF EXISTS `import_items`");
        db.execSQL("DROP TABLE IF EXISTS `settings`");
        db.execSQL("DROP TABLE IF EXISTS `feed_source_toggles`");
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onDestructiveMigration(db);
          }
        }
      }

      @Override
      public void onCreate(@NonNull final SupportSQLiteDatabase db) {
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onCreate(db);
          }
        }
      }

      @Override
      public void onOpen(@NonNull final SupportSQLiteDatabase db) {
        mDatabase = db;
        db.execSQL("PRAGMA foreign_keys = ON");
        internalInitInvalidationTracker(db);
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onOpen(db);
          }
        }
      }

      @Override
      public void onPreMigrate(@NonNull final SupportSQLiteDatabase db) {
        DBUtil.dropFtsSyncTriggers(db);
      }

      @Override
      public void onPostMigrate(@NonNull final SupportSQLiteDatabase db) {
      }

      @Override
      @NonNull
      public RoomOpenHelper.ValidationResult onValidateSchema(
          @NonNull final SupportSQLiteDatabase db) {
        final HashMap<String, TableInfo.Column> _columnsPeople = new HashMap<String, TableInfo.Column>(7);
        _columnsPeople.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("display_name", new TableInfo.Column("display_name", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("pan_masked", new TableInfo.Column("pan_masked", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("relationship", new TableInfo.Column("relationship", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("created_at", new TableInfo.Column("created_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("updated_at", new TableInfo.Column("updated_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPeople.put("archived_at", new TableInfo.Column("archived_at", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysPeople = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesPeople = new HashSet<TableInfo.Index>(1);
        _indicesPeople.add(new TableInfo.Index("index_people_pan_masked", false, Arrays.asList("pan_masked"), Arrays.asList("ASC")));
        final TableInfo _infoPeople = new TableInfo("people", _columnsPeople, _foreignKeysPeople, _indicesPeople);
        final TableInfo _existingPeople = TableInfo.read(db, "people");
        if (!_infoPeople.equals(_existingPeople)) {
          return new RoomOpenHelper.ValidationResult(false, "people(com.homefolio.database.PersonEntity).\n"
                  + " Expected:\n" + _infoPeople + "\n"
                  + " Found:\n" + _existingPeople);
        }
        final HashMap<String, TableInfo.Column> _columnsAccounts = new HashMap<String, TableInfo.Column>(9);
        _columnsAccounts.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("person_id", new TableInfo.Column("person_id", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("type", new TableInfo.Column("type", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("label", new TableInfo.Column("label", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("institution", new TableInfo.Column("institution", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("identifier_masked", new TableInfo.Column("identifier_masked", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("created_at", new TableInfo.Column("created_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("updated_at", new TableInfo.Column("updated_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsAccounts.put("archived_at", new TableInfo.Column("archived_at", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysAccounts = new HashSet<TableInfo.ForeignKey>(1);
        _foreignKeysAccounts.add(new TableInfo.ForeignKey("people", "RESTRICT", "NO ACTION", Arrays.asList("person_id"), Arrays.asList("id")));
        final HashSet<TableInfo.Index> _indicesAccounts = new HashSet<TableInfo.Index>(1);
        _indicesAccounts.add(new TableInfo.Index("index_accounts_person_id", false, Arrays.asList("person_id"), Arrays.asList("ASC")));
        final TableInfo _infoAccounts = new TableInfo("accounts", _columnsAccounts, _foreignKeysAccounts, _indicesAccounts);
        final TableInfo _existingAccounts = TableInfo.read(db, "accounts");
        if (!_infoAccounts.equals(_existingAccounts)) {
          return new RoomOpenHelper.ValidationResult(false, "accounts(com.homefolio.database.AccountEntity).\n"
                  + " Expected:\n" + _infoAccounts + "\n"
                  + " Found:\n" + _existingAccounts);
        }
        final HashMap<String, TableInfo.Column> _columnsInstruments = new HashMap<String, TableInfo.Column>(9);
        _columnsInstruments.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("asset_class", new TableInfo.Column("asset_class", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("name", new TableInfo.Column("name", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("isin", new TableInfo.Column("isin", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("scheme_code", new TableInfo.Column("scheme_code", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("symbol", new TableInfo.Column("symbol", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("currency", new TableInfo.Column("currency", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("created_at", new TableInfo.Column("created_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsInstruments.put("updated_at", new TableInfo.Column("updated_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysInstruments = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesInstruments = new HashSet<TableInfo.Index>(3);
        _indicesInstruments.add(new TableInfo.Index("index_instruments_isin", true, Arrays.asList("isin"), Arrays.asList("ASC")));
        _indicesInstruments.add(new TableInfo.Index("index_instruments_asset_class_scheme_code", false, Arrays.asList("asset_class", "scheme_code"), Arrays.asList("ASC", "ASC")));
        _indicesInstruments.add(new TableInfo.Index("index_instruments_asset_class_symbol", false, Arrays.asList("asset_class", "symbol"), Arrays.asList("ASC", "ASC")));
        final TableInfo _infoInstruments = new TableInfo("instruments", _columnsInstruments, _foreignKeysInstruments, _indicesInstruments);
        final TableInfo _existingInstruments = TableInfo.read(db, "instruments");
        if (!_infoInstruments.equals(_existingInstruments)) {
          return new RoomOpenHelper.ValidationResult(false, "instruments(com.homefolio.database.InstrumentEntity).\n"
                  + " Expected:\n" + _infoInstruments + "\n"
                  + " Found:\n" + _existingInstruments);
        }
        final HashMap<String, TableInfo.Column> _columnsLedgerEvents = new HashMap<String, TableInfo.Column>(30);
        _columnsLedgerEvents.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("type", new TableInfo.Column("type", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("account_id", new TableInfo.Column("account_id", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("instrument_id", new TableInfo.Column("instrument_id", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("person_id", new TableInfo.Column("person_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("business_date", new TableInfo.Column("business_date", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("recorded_at", new TableInfo.Column("recorded_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("dedup_key", new TableInfo.Column("dedup_key", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("occurrence_index", new TableInfo.Column("occurrence_index", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("source", new TableInfo.Column("source", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("quality_state", new TableInfo.Column("quality_state", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("quality_reasons", new TableInfo.Column("quality_reasons", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("import_id", new TableInfo.Column("import_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("reversal_of", new TableInfo.Column("reversal_of", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("reversal_reason", new TableInfo.Column("reversal_reason", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("quantity", new TableInfo.Column("quantity", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("price_per_unit", new TableInfo.Column("price_per_unit", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("total_cost", new TableInfo.Column("total_cost", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("total_proceeds", new TableInfo.Column("total_proceeds", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("fees", new TableInfo.Column("fees", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("amount", new TableInfo.Column("amount", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("quantity_held", new TableInfo.Column("quantity_held", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("cost_per_unit", new TableInfo.Column("cost_per_unit", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("acquired_date", new TableInfo.Column("acquired_date", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("ratio_numerator", new TableInfo.Column("ratio_numerator", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("ratio_denominator", new TableInfo.Column("ratio_denominator", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("from_account_id", new TableInfo.Column("from_account_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("to_account_id", new TableInfo.Column("to_account_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("description", new TableInfo.Column("description", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsLedgerEvents.put("currency", new TableInfo.Column("currency", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysLedgerEvents = new HashSet<TableInfo.ForeignKey>(7);
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("accounts", "RESTRICT", "NO ACTION", Arrays.asList("account_id"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("instruments", "RESTRICT", "NO ACTION", Arrays.asList("instrument_id"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("people", "RESTRICT", "NO ACTION", Arrays.asList("person_id"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("imports", "RESTRICT", "NO ACTION", Arrays.asList("import_id"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("ledger_events", "RESTRICT", "NO ACTION", Arrays.asList("reversal_of"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("accounts", "RESTRICT", "NO ACTION", Arrays.asList("from_account_id"), Arrays.asList("id")));
        _foreignKeysLedgerEvents.add(new TableInfo.ForeignKey("accounts", "RESTRICT", "NO ACTION", Arrays.asList("to_account_id"), Arrays.asList("id")));
        final HashSet<TableInfo.Index> _indicesLedgerEvents = new HashSet<TableInfo.Index>(8);
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_dedup_key_occurrence_index", true, Arrays.asList("dedup_key", "occurrence_index"), Arrays.asList("ASC", "ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_reversal_of", true, Arrays.asList("reversal_of"), Arrays.asList("ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_account_id", false, Arrays.asList("account_id"), Arrays.asList("ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_instrument_id_business_date", false, Arrays.asList("instrument_id", "business_date"), Arrays.asList("ASC", "ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_person_id_business_date", false, Arrays.asList("person_id", "business_date"), Arrays.asList("ASC", "ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_business_date", false, Arrays.asList("business_date"), Arrays.asList("ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_import_id", false, Arrays.asList("import_id"), Arrays.asList("ASC")));
        _indicesLedgerEvents.add(new TableInfo.Index("index_ledger_events_recorded_at", false, Arrays.asList("recorded_at"), Arrays.asList("ASC")));
        final TableInfo _infoLedgerEvents = new TableInfo("ledger_events", _columnsLedgerEvents, _foreignKeysLedgerEvents, _indicesLedgerEvents);
        final TableInfo _existingLedgerEvents = TableInfo.read(db, "ledger_events");
        if (!_infoLedgerEvents.equals(_existingLedgerEvents)) {
          return new RoomOpenHelper.ValidationResult(false, "ledger_events(com.homefolio.database.LedgerEventEntity).\n"
                  + " Expected:\n" + _infoLedgerEvents + "\n"
                  + " Found:\n" + _existingLedgerEvents);
        }
        final HashMap<String, TableInfo.Column> _columnsPrices = new HashMap<String, TableInfo.Column>(7);
        _columnsPrices.put("instrument_id", new TableInfo.Column("instrument_id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("source", new TableInfo.Column("source", "TEXT", true, 2, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("as_of", new TableInfo.Column("as_of", "TEXT", true, 3, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("price", new TableInfo.Column("price", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("fetched_at", new TableInfo.Column("fetched_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("feed_instrument_key", new TableInfo.Column("feed_instrument_key", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsPrices.put("currency", new TableInfo.Column("currency", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysPrices = new HashSet<TableInfo.ForeignKey>(1);
        _foreignKeysPrices.add(new TableInfo.ForeignKey("instruments", "RESTRICT", "NO ACTION", Arrays.asList("instrument_id"), Arrays.asList("id")));
        final HashSet<TableInfo.Index> _indicesPrices = new HashSet<TableInfo.Index>(2);
        _indicesPrices.add(new TableInfo.Index("index_prices_instrument_id_as_of", false, Arrays.asList("instrument_id", "as_of"), Arrays.asList("ASC", "ASC")));
        _indicesPrices.add(new TableInfo.Index("index_prices_as_of", false, Arrays.asList("as_of"), Arrays.asList("ASC")));
        final TableInfo _infoPrices = new TableInfo("prices", _columnsPrices, _foreignKeysPrices, _indicesPrices);
        final TableInfo _existingPrices = TableInfo.read(db, "prices");
        if (!_infoPrices.equals(_existingPrices)) {
          return new RoomOpenHelper.ValidationResult(false, "prices(com.homefolio.database.PriceEntity).\n"
                  + " Expected:\n" + _infoPrices + "\n"
                  + " Found:\n" + _existingPrices);
        }
        final HashMap<String, TableInfo.Column> _columnsRequestLog = new HashMap<String, TableInfo.Column>(8);
        _columnsRequestLog.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("timestamp", new TableInfo.Column("timestamp", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("source", new TableInfo.Column("source", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("purpose", new TableInfo.Column("purpose", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("identifiers_sent", new TableInfo.Column("identifiers_sent", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("response_bytes", new TableInfo.Column("response_bytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("outcome", new TableInfo.Column("outcome", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsRequestLog.put("http_status", new TableInfo.Column("http_status", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysRequestLog = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesRequestLog = new HashSet<TableInfo.Index>(2);
        _indicesRequestLog.add(new TableInfo.Index("index_request_log_timestamp", false, Arrays.asList("timestamp"), Arrays.asList("ASC")));
        _indicesRequestLog.add(new TableInfo.Index("index_request_log_source_timestamp", false, Arrays.asList("source", "timestamp"), Arrays.asList("ASC", "ASC")));
        final TableInfo _infoRequestLog = new TableInfo("request_log", _columnsRequestLog, _foreignKeysRequestLog, _indicesRequestLog);
        final TableInfo _existingRequestLog = TableInfo.read(db, "request_log");
        if (!_infoRequestLog.equals(_existingRequestLog)) {
          return new RoomOpenHelper.ValidationResult(false, "request_log(com.homefolio.database.RequestLogEntity).\n"
                  + " Expected:\n" + _infoRequestLog + "\n"
                  + " Found:\n" + _existingRequestLog);
        }
        final HashMap<String, TableInfo.Column> _columnsImports = new HashMap<String, TableInfo.Column>(17);
        _columnsImports.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("source_kind", new TableInfo.Column("source_kind", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("file_name_sanitised", new TableInfo.Column("file_name_sanitised", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("file_hash", new TableInfo.Column("file_hash", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("pan_masked", new TableInfo.Column("pan_masked", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("person_id", new TableInfo.Column("person_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("period_start", new TableInfo.Column("period_start", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("period_end", new TableInfo.Column("period_end", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("status", new TableInfo.Column("status", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("committed_at", new TableInfo.Column("committed_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("undone_at", new TableInfo.Column("undone_at", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("total_rows", new TableInfo.Column("total_rows", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("new_count", new TableInfo.Column("new_count", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("duplicate_count", new TableInfo.Column("duplicate_count", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("conflict_count", new TableInfo.Column("conflict_count", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("skipped_rows", new TableInfo.Column("skipped_rows", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImports.put("warnings", new TableInfo.Column("warnings", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysImports = new HashSet<TableInfo.ForeignKey>(1);
        _foreignKeysImports.add(new TableInfo.ForeignKey("people", "RESTRICT", "NO ACTION", Arrays.asList("person_id"), Arrays.asList("id")));
        final HashSet<TableInfo.Index> _indicesImports = new HashSet<TableInfo.Index>(3);
        _indicesImports.add(new TableInfo.Index("index_imports_committed_at", false, Arrays.asList("committed_at"), Arrays.asList("ASC")));
        _indicesImports.add(new TableInfo.Index("index_imports_person_id", false, Arrays.asList("person_id"), Arrays.asList("ASC")));
        _indicesImports.add(new TableInfo.Index("index_imports_file_hash", false, Arrays.asList("file_hash"), Arrays.asList("ASC")));
        final TableInfo _infoImports = new TableInfo("imports", _columnsImports, _foreignKeysImports, _indicesImports);
        final TableInfo _existingImports = TableInfo.read(db, "imports");
        if (!_infoImports.equals(_existingImports)) {
          return new RoomOpenHelper.ValidationResult(false, "imports(com.homefolio.database.ImportEntity).\n"
                  + " Expected:\n" + _infoImports + "\n"
                  + " Found:\n" + _existingImports);
        }
        final HashMap<String, TableInfo.Column> _columnsImportItems = new HashMap<String, TableInfo.Column>(8);
        _columnsImportItems.put("id", new TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("import_id", new TableInfo.Column("import_id", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("event_id", new TableInfo.Column("event_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("classification", new TableInfo.Column("classification", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("source_row", new TableInfo.Column("source_row", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("external_id", new TableInfo.Column("external_id", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("dedup_key", new TableInfo.Column("dedup_key", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsImportItems.put("occurrence_index", new TableInfo.Column("occurrence_index", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysImportItems = new HashSet<TableInfo.ForeignKey>(2);
        _foreignKeysImportItems.add(new TableInfo.ForeignKey("imports", "RESTRICT", "NO ACTION", Arrays.asList("import_id"), Arrays.asList("id")));
        _foreignKeysImportItems.add(new TableInfo.ForeignKey("ledger_events", "RESTRICT", "NO ACTION", Arrays.asList("event_id"), Arrays.asList("id")));
        final HashSet<TableInfo.Index> _indicesImportItems = new HashSet<TableInfo.Index>(3);
        _indicesImportItems.add(new TableInfo.Index("index_import_items_import_id", false, Arrays.asList("import_id"), Arrays.asList("ASC")));
        _indicesImportItems.add(new TableInfo.Index("index_import_items_event_id", false, Arrays.asList("event_id"), Arrays.asList("ASC")));
        _indicesImportItems.add(new TableInfo.Index("index_import_items_import_id_source_row", true, Arrays.asList("import_id", "source_row"), Arrays.asList("ASC", "ASC")));
        final TableInfo _infoImportItems = new TableInfo("import_items", _columnsImportItems, _foreignKeysImportItems, _indicesImportItems);
        final TableInfo _existingImportItems = TableInfo.read(db, "import_items");
        if (!_infoImportItems.equals(_existingImportItems)) {
          return new RoomOpenHelper.ValidationResult(false, "import_items(com.homefolio.database.ImportItemEntity).\n"
                  + " Expected:\n" + _infoImportItems + "\n"
                  + " Found:\n" + _existingImportItems);
        }
        final HashMap<String, TableInfo.Column> _columnsSettings = new HashMap<String, TableInfo.Column>(10);
        _columnsSettings.put("id", new TableInfo.Column("id", "INTEGER", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("feed_consent_state", new TableInfo.Column("feed_consent_state", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("feed_consent_decided_at", new TableInfo.Column("feed_consent_decided_at", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("app_lock_method", new TableInfo.Column("app_lock_method", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("auto_lock_seconds", new TableInfo.Column("auto_lock_seconds", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("hide_in_recents", new TableInfo.Column("hide_in_recents", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("mask_amounts_while_locked", new TableInfo.Column("mask_amounts_while_locked", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("ledger_version", new TableInfo.Column("ledger_version", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("created_at", new TableInfo.Column("created_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsSettings.put("updated_at", new TableInfo.Column("updated_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysSettings = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesSettings = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoSettings = new TableInfo("settings", _columnsSettings, _foreignKeysSettings, _indicesSettings);
        final TableInfo _existingSettings = TableInfo.read(db, "settings");
        if (!_infoSettings.equals(_existingSettings)) {
          return new RoomOpenHelper.ValidationResult(false, "settings(com.homefolio.database.SettingsEntity).\n"
                  + " Expected:\n" + _infoSettings + "\n"
                  + " Found:\n" + _existingSettings);
        }
        final HashMap<String, TableInfo.Column> _columnsFeedSourceToggles = new HashMap<String, TableInfo.Column>(3);
        _columnsFeedSourceToggles.put("source", new TableInfo.Column("source", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFeedSourceToggles.put("enabled", new TableInfo.Column("enabled", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFeedSourceToggles.put("updated_at", new TableInfo.Column("updated_at", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysFeedSourceToggles = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesFeedSourceToggles = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoFeedSourceToggles = new TableInfo("feed_source_toggles", _columnsFeedSourceToggles, _foreignKeysFeedSourceToggles, _indicesFeedSourceToggles);
        final TableInfo _existingFeedSourceToggles = TableInfo.read(db, "feed_source_toggles");
        if (!_infoFeedSourceToggles.equals(_existingFeedSourceToggles)) {
          return new RoomOpenHelper.ValidationResult(false, "feed_source_toggles(com.homefolio.database.FeedSourceToggleEntity).\n"
                  + " Expected:\n" + _infoFeedSourceToggles + "\n"
                  + " Found:\n" + _existingFeedSourceToggles);
        }
        return new RoomOpenHelper.ValidationResult(true, null);
      }
    }, "770100b97d74bd783f1ee7e075673043", "78b5c2114875b577c7cae210bb46cb42");
    final SupportSQLiteOpenHelper.Configuration _sqliteConfig = SupportSQLiteOpenHelper.Configuration.builder(config.context).name(config.name).callback(_openCallback).build();
    final SupportSQLiteOpenHelper _helper = config.sqliteOpenHelperFactory.create(_sqliteConfig);
    return _helper;
  }

  @Override
  @NonNull
  protected InvalidationTracker createInvalidationTracker() {
    final HashMap<String, String> _shadowTablesMap = new HashMap<String, String>(0);
    final HashMap<String, Set<String>> _viewTables = new HashMap<String, Set<String>>(0);
    return new InvalidationTracker(this, _shadowTablesMap, _viewTables, "people","accounts","instruments","ledger_events","prices","request_log","imports","import_items","settings","feed_source_toggles");
  }

  @Override
  public void clearAllTables() {
    super.assertNotMainThread();
    final SupportSQLiteDatabase _db = super.getOpenHelper().getWritableDatabase();
    final boolean _supportsDeferForeignKeys = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP;
    try {
      if (!_supportsDeferForeignKeys) {
        _db.execSQL("PRAGMA foreign_keys = FALSE");
      }
      super.beginTransaction();
      if (_supportsDeferForeignKeys) {
        _db.execSQL("PRAGMA defer_foreign_keys = TRUE");
      }
      _db.execSQL("DELETE FROM `ledger_events`");
      _db.execSQL("DELETE FROM `accounts`");
      _db.execSQL("DELETE FROM `people`");
      _db.execSQL("DELETE FROM `prices`");
      _db.execSQL("DELETE FROM `instruments`");
      _db.execSQL("DELETE FROM `request_log`");
      _db.execSQL("DELETE FROM `import_items`");
      _db.execSQL("DELETE FROM `imports`");
      _db.execSQL("DELETE FROM `settings`");
      _db.execSQL("DELETE FROM `feed_source_toggles`");
      super.setTransactionSuccessful();
    } finally {
      super.endTransaction();
      if (!_supportsDeferForeignKeys) {
        _db.execSQL("PRAGMA foreign_keys = TRUE");
      }
      _db.query("PRAGMA wal_checkpoint(FULL)").close();
      if (!_db.inTransaction()) {
        _db.execSQL("VACUUM");
      }
    }
  }

  @Override
  @NonNull
  protected Map<Class<?>, List<Class<?>>> getRequiredTypeConverters() {
    final HashMap<Class<?>, List<Class<?>>> _typeConvertersMap = new HashMap<Class<?>, List<Class<?>>>();
    _typeConvertersMap.put(PersonDao.class, PersonDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(AccountDao.class, AccountDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(InstrumentDao.class, InstrumentDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(LedgerEventDao.class, LedgerEventDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(PriceDao.class, PriceDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(RequestLogDao.class, RequestLogDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(ImportDao.class, ImportDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(SettingsDao.class, SettingsDao_Impl.getRequiredConverters());
    return _typeConvertersMap;
  }

  @Override
  @NonNull
  public Set<Class<? extends AutoMigrationSpec>> getRequiredAutoMigrationSpecs() {
    final HashSet<Class<? extends AutoMigrationSpec>> _autoMigrationSpecsSet = new HashSet<Class<? extends AutoMigrationSpec>>();
    return _autoMigrationSpecsSet;
  }

  @Override
  @NonNull
  public List<Migration> getAutoMigrations(
      @NonNull final Map<Class<? extends AutoMigrationSpec>, AutoMigrationSpec> autoMigrationSpecs) {
    final List<Migration> _autoMigrations = new ArrayList<Migration>();
    return _autoMigrations;
  }

  @Override
  public PersonDao personDao() {
    if (_personDao != null) {
      return _personDao;
    } else {
      synchronized(this) {
        if(_personDao == null) {
          _personDao = new PersonDao_Impl(this);
        }
        return _personDao;
      }
    }
  }

  @Override
  public AccountDao accountDao() {
    if (_accountDao != null) {
      return _accountDao;
    } else {
      synchronized(this) {
        if(_accountDao == null) {
          _accountDao = new AccountDao_Impl(this);
        }
        return _accountDao;
      }
    }
  }

  @Override
  public InstrumentDao instrumentDao() {
    if (_instrumentDao != null) {
      return _instrumentDao;
    } else {
      synchronized(this) {
        if(_instrumentDao == null) {
          _instrumentDao = new InstrumentDao_Impl(this);
        }
        return _instrumentDao;
      }
    }
  }

  @Override
  public LedgerEventDao ledgerEventDao() {
    if (_ledgerEventDao != null) {
      return _ledgerEventDao;
    } else {
      synchronized(this) {
        if(_ledgerEventDao == null) {
          _ledgerEventDao = new LedgerEventDao_Impl(this);
        }
        return _ledgerEventDao;
      }
    }
  }

  @Override
  public PriceDao priceDao() {
    if (_priceDao != null) {
      return _priceDao;
    } else {
      synchronized(this) {
        if(_priceDao == null) {
          _priceDao = new PriceDao_Impl(this);
        }
        return _priceDao;
      }
    }
  }

  @Override
  public RequestLogDao requestLogDao() {
    if (_requestLogDao != null) {
      return _requestLogDao;
    } else {
      synchronized(this) {
        if(_requestLogDao == null) {
          _requestLogDao = new RequestLogDao_Impl(this);
        }
        return _requestLogDao;
      }
    }
  }

  @Override
  public ImportDao importDao() {
    if (_importDao != null) {
      return _importDao;
    } else {
      synchronized(this) {
        if(_importDao == null) {
          _importDao = new ImportDao_Impl(this);
        }
        return _importDao;
      }
    }
  }

  @Override
  public SettingsDao settingsDao() {
    if (_settingsDao != null) {
      return _settingsDao;
    } else {
      synchronized(this) {
        if(_settingsDao == null) {
          _settingsDao = new SettingsDao_Impl(this);
        }
        return _settingsDao;
      }
    }
  }
}
