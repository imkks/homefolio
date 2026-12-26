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
import com.homefolio.model.AssetClass;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import javax.annotation.processing.Generated;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.flow.Flow;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class InstrumentDao_Impl implements InstrumentDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<InstrumentEntity> __insertionAdapterOfInstrumentEntity;

  private final Converters __converters = new Converters();

  private final EntityInsertionAdapter<InstrumentEntity> __insertionAdapterOfInstrumentEntity_1;

  private final EntityDeletionOrUpdateAdapter<InstrumentEntity> __updateAdapterOfInstrumentEntity;

  private final SharedSQLiteStatement __preparedStmtOfWipeAllInstruments;

  public InstrumentDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfInstrumentEntity = new EntityInsertionAdapter<InstrumentEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR ABORT INTO `instruments` (`id`,`asset_class`,`name`,`isin`,`scheme_code`,`symbol`,`currency`,`created_at`,`updated_at`) VALUES (?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final InstrumentEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.assetClassToString(entity.getAssetClass());
        statement.bindString(2, _tmp_1);
        statement.bindString(3, entity.getName());
        if (entity.getIsin() == null) {
          statement.bindNull(4);
        } else {
          statement.bindString(4, entity.getIsin());
        }
        if (entity.getSchemeCode() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getSchemeCode());
        }
        if (entity.getSymbol() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getSymbol());
        }
        statement.bindString(7, entity.getCurrency());
        final Long _tmp_2 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_2 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_2);
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_3);
        }
      }
    };
    this.__insertionAdapterOfInstrumentEntity_1 = new EntityInsertionAdapter<InstrumentEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR IGNORE INTO `instruments` (`id`,`asset_class`,`name`,`isin`,`scheme_code`,`symbol`,`currency`,`created_at`,`updated_at`) VALUES (?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final InstrumentEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.assetClassToString(entity.getAssetClass());
        statement.bindString(2, _tmp_1);
        statement.bindString(3, entity.getName());
        if (entity.getIsin() == null) {
          statement.bindNull(4);
        } else {
          statement.bindString(4, entity.getIsin());
        }
        if (entity.getSchemeCode() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getSchemeCode());
        }
        if (entity.getSymbol() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getSymbol());
        }
        statement.bindString(7, entity.getCurrency());
        final Long _tmp_2 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_2 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_2);
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_3);
        }
      }
    };
    this.__updateAdapterOfInstrumentEntity = new EntityDeletionOrUpdateAdapter<InstrumentEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "UPDATE OR ABORT `instruments` SET `id` = ?,`asset_class` = ?,`name` = ?,`isin` = ?,`scheme_code` = ?,`symbol` = ?,`currency` = ?,`created_at` = ?,`updated_at` = ? WHERE `id` = ?";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final InstrumentEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.assetClassToString(entity.getAssetClass());
        statement.bindString(2, _tmp_1);
        statement.bindString(3, entity.getName());
        if (entity.getIsin() == null) {
          statement.bindNull(4);
        } else {
          statement.bindString(4, entity.getIsin());
        }
        if (entity.getSchemeCode() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getSchemeCode());
        }
        if (entity.getSymbol() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getSymbol());
        }
        statement.bindString(7, entity.getCurrency());
        final Long _tmp_2 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_2 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_2);
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_3);
        }
        final String _tmp_4 = __converters.uuidToString(entity.getId());
        if (_tmp_4 == null) {
          statement.bindNull(10);
        } else {
          statement.bindString(10, _tmp_4);
        }
      }
    };
    this.__preparedStmtOfWipeAllInstruments = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM instruments";
        return _query;
      }
    };
  }

  @Override
  public Object insert(final InstrumentEntity instrument,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfInstrumentEntity.insert(instrument);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object insertAll(final List<InstrumentEntity> instruments,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfInstrumentEntity.insert(instruments);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object insertAllIgnore(final List<InstrumentEntity> instruments,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfInstrumentEntity_1.insert(instruments);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object update(final InstrumentEntity instrument,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __updateAdapterOfInstrumentEntity.handle(instrument);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllInstruments(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllInstruments.acquire();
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
          __preparedStmtOfWipeAllInstruments.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<InstrumentEntity>> observeAll() {
    final String _sql = "SELECT * FROM instruments ORDER BY name ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"instruments"}, new Callable<List<InstrumentEntity>>() {
      @Override
      @NonNull
      public List<InstrumentEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<InstrumentEntity> _result = new ArrayList<InstrumentEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final InstrumentEntity _item;
            final UUID _tmpId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_1;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_2);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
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
            _item = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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
  public Object observeAllSnapshot(final Continuation<? super List<InstrumentEntity>> $completion) {
    final String _sql = "SELECT * FROM instruments ORDER BY name ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<InstrumentEntity>>() {
      @Override
      @NonNull
      public List<InstrumentEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<InstrumentEntity> _result = new ArrayList<InstrumentEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final InstrumentEntity _item;
            final UUID _tmpId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_1;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_2);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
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
            _item = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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

  @Override
  public Object getById(final UUID id, final Continuation<? super InstrumentEntity> $completion) {
    final String _sql = "SELECT * FROM instruments WHERE id = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(id);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<InstrumentEntity>() {
      @Override
      @Nullable
      public InstrumentEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final InstrumentEntity _result;
          if (_cursor.moveToFirst()) {
            final UUID _tmpId;
            final String _tmp_1;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp_1 = null;
            } else {
              _tmp_1 = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_2 = __converters.stringToUuid(_tmp_1);
            if (_tmp_2 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_2;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_3;
            _tmp_3 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_3);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            final Instant _tmpCreatedAt;
            final Long _tmp_4;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_5 = __converters.epochMilliToInstant(_tmp_4);
            if (_tmp_5 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_5;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_7;
            }
            _result = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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
  public Object findByIsin(final String isin,
      final Continuation<? super InstrumentEntity> $completion) {
    final String _sql = "SELECT * FROM instruments WHERE isin = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, isin);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<InstrumentEntity>() {
      @Override
      @Nullable
      public InstrumentEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final InstrumentEntity _result;
          if (_cursor.moveToFirst()) {
            final UUID _tmpId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_1;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_2);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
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
            _result = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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
  public Object findBySchemeCode(final String assetClass, final String schemeCode,
      final Continuation<? super List<InstrumentEntity>> $completion) {
    final String _sql = "SELECT * FROM instruments WHERE asset_class = ? AND scheme_code = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, assetClass);
    _argIndex = 2;
    _statement.bindString(_argIndex, schemeCode);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<InstrumentEntity>>() {
      @Override
      @NonNull
      public List<InstrumentEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<InstrumentEntity> _result = new ArrayList<InstrumentEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final InstrumentEntity _item;
            final UUID _tmpId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_1;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_2);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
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
            _item = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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

  @Override
  public Object findBySymbol(final String assetClass, final String symbol,
      final Continuation<? super List<InstrumentEntity>> $completion) {
    final String _sql = "SELECT * FROM instruments WHERE asset_class = ? AND symbol = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, assetClass);
    _argIndex = 2;
    _statement.bindString(_argIndex, symbol);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<InstrumentEntity>>() {
      @Override
      @NonNull
      public List<InstrumentEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfAssetClass = CursorUtil.getColumnIndexOrThrow(_cursor, "asset_class");
          final int _cursorIndexOfName = CursorUtil.getColumnIndexOrThrow(_cursor, "name");
          final int _cursorIndexOfIsin = CursorUtil.getColumnIndexOrThrow(_cursor, "isin");
          final int _cursorIndexOfSchemeCode = CursorUtil.getColumnIndexOrThrow(_cursor, "scheme_code");
          final int _cursorIndexOfSymbol = CursorUtil.getColumnIndexOrThrow(_cursor, "symbol");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final List<InstrumentEntity> _result = new ArrayList<InstrumentEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final InstrumentEntity _item;
            final UUID _tmpId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpId = _tmp_1;
            }
            final AssetClass _tmpAssetClass;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfAssetClass);
            _tmpAssetClass = __converters.stringToAssetClass(_tmp_2);
            final String _tmpName;
            _tmpName = _cursor.getString(_cursorIndexOfName);
            final String _tmpIsin;
            if (_cursor.isNull(_cursorIndexOfIsin)) {
              _tmpIsin = null;
            } else {
              _tmpIsin = _cursor.getString(_cursorIndexOfIsin);
            }
            final String _tmpSchemeCode;
            if (_cursor.isNull(_cursorIndexOfSchemeCode)) {
              _tmpSchemeCode = null;
            } else {
              _tmpSchemeCode = _cursor.getString(_cursorIndexOfSchemeCode);
            }
            final String _tmpSymbol;
            if (_cursor.isNull(_cursorIndexOfSymbol)) {
              _tmpSymbol = null;
            } else {
              _tmpSymbol = _cursor.getString(_cursorIndexOfSymbol);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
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
            _item = new InstrumentEntity(_tmpId,_tmpAssetClass,_tmpName,_tmpIsin,_tmpSchemeCode,_tmpSymbol,_tmpCurrency,_tmpCreatedAt,_tmpUpdatedAt);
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
