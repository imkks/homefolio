package com.homefolio.database;

import android.database.Cursor;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.CoroutinesRoom;
import androidx.room.EntityDeletionOrUpdateAdapter;
import androidx.room.EntityInsertionAdapter;
import androidx.room.RoomDatabase;
import androidx.room.RoomSQLiteQuery;
import androidx.room.SharedSQLiteStatement;
import androidx.room.util.CursorUtil;
import androidx.room.util.DBUtil;
import androidx.sqlite.db.SupportSQLiteStatement;
import java.lang.Class;
import java.lang.Exception;
import java.lang.IllegalStateException;
import java.lang.Long;
import java.lang.Object;
import java.lang.Override;
import java.lang.String;
import java.lang.SuppressWarnings;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import javax.annotation.processing.Generated;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.flow.Flow;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class SettingsDao_Impl implements SettingsDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<SettingsEntity> __insertionAdapterOfSettingsEntity;

  private final Converters __converters = new Converters();

  private final EntityInsertionAdapter<FeedSourceToggleEntity> __insertionAdapterOfFeedSourceToggleEntity;

  private final EntityDeletionOrUpdateAdapter<SettingsEntity> __updateAdapterOfSettingsEntity;

  private final SharedSQLiteStatement __preparedStmtOfIncrementLedgerVersion;

  private final SharedSQLiteStatement __preparedStmtOfClearFeedToggles;

  private final SharedSQLiteStatement __preparedStmtOfWipeSettings;

  public SettingsDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfSettingsEntity = new EntityInsertionAdapter<SettingsEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR IGNORE INTO `settings` (`id`,`feed_consent_state`,`feed_consent_decided_at`,`app_lock_method`,`auto_lock_seconds`,`hide_in_recents`,`mask_amounts_while_locked`,`ledger_version`,`created_at`,`updated_at`) VALUES (?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final SettingsEntity entity) {
        statement.bindLong(1, entity.getId());
        statement.bindString(2, entity.getFeedConsentState());
        final Long _tmp = __converters.instantToEpochMilli(entity.getFeedConsentDecidedAt());
        if (_tmp == null) {
          statement.bindNull(3);
        } else {
          statement.bindLong(3, _tmp);
        }
        statement.bindString(4, entity.getAppLockMethod());
        statement.bindLong(5, entity.getAutoLockSeconds());
        final int _tmp_1 = entity.getHideInRecents() ? 1 : 0;
        statement.bindLong(6, _tmp_1);
        final int _tmp_2 = entity.getMaskAmountsWhileLocked() ? 1 : 0;
        statement.bindLong(7, _tmp_2);
        statement.bindLong(8, entity.getLedgerVersion());
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_3);
        }
        final Long _tmp_4 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_4 == null) {
          statement.bindNull(10);
        } else {
          statement.bindLong(10, _tmp_4);
        }
      }
    };
    this.__insertionAdapterOfFeedSourceToggleEntity = new EntityInsertionAdapter<FeedSourceToggleEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `feed_source_toggles` (`source`,`enabled`,`updated_at`) VALUES (?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final FeedSourceToggleEntity entity) {
        statement.bindString(1, entity.getSource());
        final int _tmp = entity.getEnabled() ? 1 : 0;
        statement.bindLong(2, _tmp);
        final Long _tmp_1 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_1 == null) {
          statement.bindNull(3);
        } else {
          statement.bindLong(3, _tmp_1);
        }
      }
    };
    this.__updateAdapterOfSettingsEntity = new EntityDeletionOrUpdateAdapter<SettingsEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "UPDATE OR ABORT `settings` SET `id` = ?,`feed_consent_state` = ?,`feed_consent_decided_at` = ?,`app_lock_method` = ?,`auto_lock_seconds` = ?,`hide_in_recents` = ?,`mask_amounts_while_locked` = ?,`ledger_version` = ?,`created_at` = ?,`updated_at` = ? WHERE `id` = ?";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final SettingsEntity entity) {
        statement.bindLong(1, entity.getId());
        statement.bindString(2, entity.getFeedConsentState());
        final Long _tmp = __converters.instantToEpochMilli(entity.getFeedConsentDecidedAt());
        if (_tmp == null) {
          statement.bindNull(3);
        } else {
          statement.bindLong(3, _tmp);
        }
        statement.bindString(4, entity.getAppLockMethod());
        statement.bindLong(5, entity.getAutoLockSeconds());
        final int _tmp_1 = entity.getHideInRecents() ? 1 : 0;
        statement.bindLong(6, _tmp_1);
        final int _tmp_2 = entity.getMaskAmountsWhileLocked() ? 1 : 0;
        statement.bindLong(7, _tmp_2);
        statement.bindLong(8, entity.getLedgerVersion());
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_3);
        }
        final Long _tmp_4 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_4 == null) {
          statement.bindNull(10);
        } else {
          statement.bindLong(10, _tmp_4);
        }
        statement.bindLong(11, entity.getId());
      }
    };
    this.__preparedStmtOfIncrementLedgerVersion = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE settings SET ledger_version = ledger_version + 1, updated_at = ? WHERE id = 1";
        return _query;
      }
    };
    this.__preparedStmtOfClearFeedToggles = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM feed_source_toggles";
        return _query;
      }
    };
    this.__preparedStmtOfWipeSettings = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM settings";
        return _query;
      }
    };
  }

  @Override
  public Object insertIfAbsent(final SettingsEntity settings,
      final Continuation<? super Long> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Long>() {
      @Override
      @NonNull
      public Long call() throws Exception {
        __db.beginTransaction();
        try {
          final Long _result = __insertionAdapterOfSettingsEntity.insertAndReturnId(settings);
          __db.setTransactionSuccessful();
          return _result;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object upsertFeedToggle(final FeedSourceToggleEntity toggle,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfFeedSourceToggleEntity.insert(toggle);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object update(final SettingsEntity settings,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __updateAdapterOfSettingsEntity.handle(settings);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object incrementLedgerVersion(final Instant at,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfIncrementLedgerVersion.acquire();
        int _argIndex = 1;
        final Long _tmp = __converters.instantToEpochMilli(at);
        if (_tmp == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindLong(_argIndex, _tmp);
        }
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfIncrementLedgerVersion.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object clearFeedToggles(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfClearFeedToggles.acquire();
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfClearFeedToggles.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllFeedToggles(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfClearFeedToggles.acquire();
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfClearFeedToggles.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeSettings(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeSettings.acquire();
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfWipeSettings.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<SettingsEntity> observe() {
    final String _sql = "SELECT * FROM settings WHERE id = 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"settings"}, new Callable<SettingsEntity>() {
      @Override
      @Nullable
      public SettingsEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfFeedConsentState = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_consent_state");
          final int _cursorIndexOfFeedConsentDecidedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_consent_decided_at");
          final int _cursorIndexOfAppLockMethod = CursorUtil.getColumnIndexOrThrow(_cursor, "app_lock_method");
          final int _cursorIndexOfAutoLockSeconds = CursorUtil.getColumnIndexOrThrow(_cursor, "auto_lock_seconds");
          final int _cursorIndexOfHideInRecents = CursorUtil.getColumnIndexOrThrow(_cursor, "hide_in_recents");
          final int _cursorIndexOfMaskAmountsWhileLocked = CursorUtil.getColumnIndexOrThrow(_cursor, "mask_amounts_while_locked");
          final int _cursorIndexOfLedgerVersion = CursorUtil.getColumnIndexOrThrow(_cursor, "ledger_version");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final SettingsEntity _result;
          if (_cursor.moveToFirst()) {
            final int _tmpId;
            _tmpId = _cursor.getInt(_cursorIndexOfId);
            final String _tmpFeedConsentState;
            _tmpFeedConsentState = _cursor.getString(_cursorIndexOfFeedConsentState);
            final Instant _tmpFeedConsentDecidedAt;
            final Long _tmp;
            if (_cursor.isNull(_cursorIndexOfFeedConsentDecidedAt)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getLong(_cursorIndexOfFeedConsentDecidedAt);
            }
            _tmpFeedConsentDecidedAt = __converters.epochMilliToInstant(_tmp);
            final String _tmpAppLockMethod;
            _tmpAppLockMethod = _cursor.getString(_cursorIndexOfAppLockMethod);
            final long _tmpAutoLockSeconds;
            _tmpAutoLockSeconds = _cursor.getLong(_cursorIndexOfAutoLockSeconds);
            final boolean _tmpHideInRecents;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfHideInRecents);
            _tmpHideInRecents = _tmp_1 != 0;
            final boolean _tmpMaskAmountsWhileLocked;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfMaskAmountsWhileLocked);
            _tmpMaskAmountsWhileLocked = _tmp_2 != 0;
            final long _tmpLedgerVersion;
            _tmpLedgerVersion = _cursor.getLong(_cursorIndexOfLedgerVersion);
            final Instant _tmpCreatedAt;
            final Long _tmp_3;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_4 = __converters.epochMilliToInstant(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_4;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_5;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_6 = __converters.epochMilliToInstant(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_6;
            }
            _result = new SettingsEntity(_tmpId,_tmpFeedConsentState,_tmpFeedConsentDecidedAt,_tmpAppLockMethod,_tmpAutoLockSeconds,_tmpHideInRecents,_tmpMaskAmountsWhileLocked,_tmpLedgerVersion,_tmpCreatedAt,_tmpUpdatedAt);
          } else {
            _result = null;
          }
          return _result;
        } finally {
          _cursor.close();
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Object get(final Continuation<? super SettingsEntity> $completion) {
    final String _sql = "SELECT * FROM settings WHERE id = 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<SettingsEntity>() {
      @Override
      @Nullable
      public SettingsEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfFeedConsentState = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_consent_state");
          final int _cursorIndexOfFeedConsentDecidedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_consent_decided_at");
          final int _cursorIndexOfAppLockMethod = CursorUtil.getColumnIndexOrThrow(_cursor, "app_lock_method");
          final int _cursorIndexOfAutoLockSeconds = CursorUtil.getColumnIndexOrThrow(_cursor, "auto_lock_seconds");
          final int _cursorIndexOfHideInRecents = CursorUtil.getColumnIndexOrThrow(_cursor, "hide_in_recents");
          final int _cursorIndexOfMaskAmountsWhileLocked = CursorUtil.getColumnIndexOrThrow(_cursor, "mask_amounts_while_locked");
          final int _cursorIndexOfLedgerVersion = CursorUtil.getColumnIndexOrThrow(_cursor, "ledger_version");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final SettingsEntity _result;
          if (_cursor.moveToFirst()) {
            final int _tmpId;
            _tmpId = _cursor.getInt(_cursorIndexOfId);
            final String _tmpFeedConsentState;
            _tmpFeedConsentState = _cursor.getString(_cursorIndexOfFeedConsentState);
            final Instant _tmpFeedConsentDecidedAt;
            final Long _tmp;
            if (_cursor.isNull(_cursorIndexOfFeedConsentDecidedAt)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getLong(_cursorIndexOfFeedConsentDecidedAt);
            }
            _tmpFeedConsentDecidedAt = __converters.epochMilliToInstant(_tmp);
            final String _tmpAppLockMethod;
            _tmpAppLockMethod = _cursor.getString(_cursorIndexOfAppLockMethod);
            final long _tmpAutoLockSeconds;
            _tmpAutoLockSeconds = _cursor.getLong(_cursorIndexOfAutoLockSeconds);
            final boolean _tmpHideInRecents;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfHideInRecents);
            _tmpHideInRecents = _tmp_1 != 0;
            final boolean _tmpMaskAmountsWhileLocked;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfMaskAmountsWhileLocked);
            _tmpMaskAmountsWhileLocked = _tmp_2 != 0;
            final long _tmpLedgerVersion;
            _tmpLedgerVersion = _cursor.getLong(_cursorIndexOfLedgerVersion);
            final Instant _tmpCreatedAt;
            final Long _tmp_3;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_4 = __converters.epochMilliToInstant(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_4;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_5;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_6 = __converters.epochMilliToInstant(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_6;
            }
            _result = new SettingsEntity(_tmpId,_tmpFeedConsentState,_tmpFeedConsentDecidedAt,_tmpAppLockMethod,_tmpAutoLockSeconds,_tmpHideInRecents,_tmpMaskAmountsWhileLocked,_tmpLedgerVersion,_tmpCreatedAt,_tmpUpdatedAt);
          } else {
            _result = null;
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<FeedSourceToggleEntity>> observeFeedToggles() {
    final String _sql = "SELECT * FROM feed_source_toggles";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"feed_source_toggles"}, new Callable<List<FeedSourceToggleEntity>>() {
      @Override
      @NonNull
      public List<FeedSourceToggleEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfEnabled = CursorUtil.getColumnIndexOrThrow(_cursor, "enabled");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<FeedSourceToggleEntity> _result = new ArrayList<FeedSourceToggleEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final FeedSourceToggleEntity _item;
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final boolean _tmpEnabled;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfEnabled);
            _tmpEnabled = _tmp != 0;
            final Instant _tmpUpdatedAt;
            final Long _tmp_1;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_1 = null;
            } else {
              _tmp_1 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_2 = __converters.epochMilliToInstant(_tmp_1);
            if (_tmp_2 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_2;
            }
            _item = new FeedSourceToggleEntity(_tmpSource,_tmpEnabled,_tmpUpdatedAt);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Object feedTogglesSnapshot(
      final Continuation<? super List<FeedSourceToggleEntity>> $completion) {
    final String _sql = "SELECT * FROM feed_source_toggles";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<FeedSourceToggleEntity>>() {
      @Override
      @NonNull
      public List<FeedSourceToggleEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfEnabled = CursorUtil.getColumnIndexOrThrow(_cursor, "enabled");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<FeedSourceToggleEntity> _result = new ArrayList<FeedSourceToggleEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final FeedSourceToggleEntity _item;
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final boolean _tmpEnabled;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfEnabled);
            _tmpEnabled = _tmp != 0;
            final Instant _tmpUpdatedAt;
            final Long _tmp_1;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_1 = null;
            } else {
              _tmp_1 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_2 = __converters.epochMilliToInstant(_tmp_1);
            if (_tmp_2 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_2;
            }
            _item = new FeedSourceToggleEntity(_tmpSource,_tmpEnabled,_tmpUpdatedAt);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @NonNull
  public static List<Class<?>> getRequiredConverters() {
    return Collections.emptyList();
  }
}
