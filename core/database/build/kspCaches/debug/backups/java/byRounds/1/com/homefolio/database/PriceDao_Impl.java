package com.homefolio.database;

import android.database.Cursor;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.CoroutinesRoom;
import androidx.room.RoomDatabase;
import androidx.room.RoomSQLiteQuery;
import androidx.room.SharedSQLiteStatement;
import androidx.room.util.CursorUtil;
import androidx.room.util.DBUtil;
import androidx.sqlite.db.SupportSQLiteStatement;
import java.lang.Class;
import java.lang.Exception;
import java.lang.IllegalStateException;
import java.lang.Integer;
import java.lang.Long;
import java.lang.Object;
import java.lang.Override;
import java.lang.String;
import java.lang.SuppressWarnings;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
public final class PriceDao_Impl implements PriceDao {
  private final RoomDatabase __db;

  private final SharedSQLiteStatement __preparedStmtOfUpsert;

  private final Converters __converters = new Converters();

  private final SharedSQLiteStatement __preparedStmtOfWipeAllPrices;

  public PriceDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__preparedStmtOfUpsert = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "\n"
                + "        INSERT INTO prices (instrument_id, source, as_of, price, fetched_at, feed_instrument_key, currency)\n"
                + "        VALUES (?, ?, ?, ?, ?, ?, ?)\n"
                + "        ON CONFLICT(instrument_id, source, as_of) DO UPDATE SET\n"
                + "            price = excluded.price,\n"
                + "            fetched_at = excluded.fetched_at,\n"
                + "            feed_instrument_key = excluded.feed_instrument_key,\n"
                + "            currency = excluded.currency\n"
                + "        WHERE excluded.fetched_at > prices.fetched_at\n"
                + "        ";
        return _query;
      }
    };
    this.__preparedStmtOfWipeAllPrices = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM prices";
        return _query;
      }
    };
  }

  @Override
  public Object upsert(final UUID instrumentId, final String source, final LocalDate asOf,
      final BigDecimal price, final Instant fetchedAt, final String feedInstrumentKey,
      final String currency, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfUpsert.acquire();
        int _argIndex = 1;
        final String _tmp = __converters.uuidToString(instrumentId);
        if (_tmp == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindString(_argIndex, _tmp);
        }
        _argIndex = 2;
        _stmt.bindString(_argIndex, source);
        _argIndex = 3;
        final String _tmp_1 = __converters.localDateToString(asOf);
        if (_tmp_1 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindString(_argIndex, _tmp_1);
        }
        _argIndex = 4;
        final String _tmp_2 = __converters.bigDecimalToString(price);
        if (_tmp_2 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindString(_argIndex, _tmp_2);
        }
        _argIndex = 5;
        final Long _tmp_3 = __converters.instantToEpochMilli(fetchedAt);
        if (_tmp_3 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindLong(_argIndex, _tmp_3);
        }
        _argIndex = 6;
        _stmt.bindString(_argIndex, feedInstrumentKey);
        _argIndex = 7;
        _stmt.bindString(_argIndex, currency);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeInsert();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfUpsert.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllPrices(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllPrices.acquire();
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
          __preparedStmtOfWipeAllPrices.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<PriceEntity> observeLatest(final UUID instrumentId) {
    final String _sql = "SELECT * FROM prices WHERE instrument_id = ? ORDER BY as_of DESC, fetched_at DESC LIMIT 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(instrumentId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"prices"}, new Callable<PriceEntity>() {
      @Override
      @Nullable
      public PriceEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfAsOf = CursorUtil.getColumnIndexOrThrow(_cursor, "as_of");
          final int _cursorIndexOfPrice = CursorUtil.getColumnIndexOrThrow(_cursor, "price");
          final int _cursorIndexOfFetchedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "fetched_at");
          final int _cursorIndexOfFeedInstrumentKey = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_instrument_key");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final PriceEntity _result;
          if (_cursor.moveToFirst()) {
            final UUID _tmpInstrumentId;
            final String _tmp_1;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_1 = null;
            } else {
              _tmp_1 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_2 = __converters.stringToUuid(_tmp_1);
            if (_tmp_2 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_2;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final LocalDate _tmpAsOf;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfAsOf)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfAsOf);
            }
            final LocalDate _tmp_4 = __converters.stringToLocalDate(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.LocalDate', but it was NULL.");
            } else {
              _tmpAsOf = _tmp_4;
            }
            final BigDecimal _tmpPrice;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfPrice)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfPrice);
            }
            final BigDecimal _tmp_6 = __converters.stringToBigDecimal(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.math.BigDecimal', but it was NULL.");
            } else {
              _tmpPrice = _tmp_6;
            }
            final Instant _tmpFetchedAt;
            final Long _tmp_7;
            if (_cursor.isNull(_cursorIndexOfFetchedAt)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getLong(_cursorIndexOfFetchedAt);
            }
            final Instant _tmp_8 = __converters.epochMilliToInstant(_tmp_7);
            if (_tmp_8 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpFetchedAt = _tmp_8;
            }
            final String _tmpFeedInstrumentKey;
            _tmpFeedInstrumentKey = _cursor.getString(_cursorIndexOfFeedInstrumentKey);
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _result = new PriceEntity(_tmpInstrumentId,_tmpSource,_tmpAsOf,_tmpPrice,_tmpFetchedAt,_tmpFeedInstrumentKey,_tmpCurrency);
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
  public Flow<List<PriceEntity>> observeLatestForAll() {
    final String _sql = "\n"
            + "        SELECT p.* FROM prices p\n"
            + "        WHERE p.as_of = (SELECT MAX(as_of) FROM prices WHERE instrument_id = p.instrument_id)\n"
            + "        ";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"prices"}, new Callable<List<PriceEntity>>() {
      @Override
      @NonNull
      public List<PriceEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfAsOf = CursorUtil.getColumnIndexOrThrow(_cursor, "as_of");
          final int _cursorIndexOfPrice = CursorUtil.getColumnIndexOrThrow(_cursor, "price");
          final int _cursorIndexOfFetchedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "fetched_at");
          final int _cursorIndexOfFeedInstrumentKey = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_instrument_key");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final List<PriceEntity> _result = new ArrayList<PriceEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final PriceEntity _item;
            final UUID _tmpInstrumentId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_1;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final LocalDate _tmpAsOf;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfAsOf)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfAsOf);
            }
            final LocalDate _tmp_3 = __converters.stringToLocalDate(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.LocalDate', but it was NULL.");
            } else {
              _tmpAsOf = _tmp_3;
            }
            final BigDecimal _tmpPrice;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPrice)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPrice);
            }
            final BigDecimal _tmp_5 = __converters.stringToBigDecimal(_tmp_4);
            if (_tmp_5 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.math.BigDecimal', but it was NULL.");
            } else {
              _tmpPrice = _tmp_5;
            }
            final Instant _tmpFetchedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfFetchedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfFetchedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpFetchedAt = _tmp_7;
            }
            final String _tmpFeedInstrumentKey;
            _tmpFeedInstrumentKey = _cursor.getString(_cursorIndexOfFeedInstrumentKey);
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _item = new PriceEntity(_tmpInstrumentId,_tmpSource,_tmpAsOf,_tmpPrice,_tmpFetchedAt,_tmpFeedInstrumentKey,_tmpCurrency);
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
  public Flow<List<PriceEntity>> observeHistory(final UUID instrumentId) {
    final String _sql = "SELECT * FROM prices WHERE instrument_id = ? ORDER BY as_of DESC, fetched_at DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(instrumentId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"prices"}, new Callable<List<PriceEntity>>() {
      @Override
      @NonNull
      public List<PriceEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfAsOf = CursorUtil.getColumnIndexOrThrow(_cursor, "as_of");
          final int _cursorIndexOfPrice = CursorUtil.getColumnIndexOrThrow(_cursor, "price");
          final int _cursorIndexOfFetchedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "fetched_at");
          final int _cursorIndexOfFeedInstrumentKey = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_instrument_key");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final List<PriceEntity> _result = new ArrayList<PriceEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final PriceEntity _item;
            final UUID _tmpInstrumentId;
            final String _tmp_1;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_1 = null;
            } else {
              _tmp_1 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_2 = __converters.stringToUuid(_tmp_1);
            if (_tmp_2 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_2;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final LocalDate _tmpAsOf;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfAsOf)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfAsOf);
            }
            final LocalDate _tmp_4 = __converters.stringToLocalDate(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.LocalDate', but it was NULL.");
            } else {
              _tmpAsOf = _tmp_4;
            }
            final BigDecimal _tmpPrice;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfPrice)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfPrice);
            }
            final BigDecimal _tmp_6 = __converters.stringToBigDecimal(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.math.BigDecimal', but it was NULL.");
            } else {
              _tmpPrice = _tmp_6;
            }
            final Instant _tmpFetchedAt;
            final Long _tmp_7;
            if (_cursor.isNull(_cursorIndexOfFetchedAt)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getLong(_cursorIndexOfFetchedAt);
            }
            final Instant _tmp_8 = __converters.epochMilliToInstant(_tmp_7);
            if (_tmp_8 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpFetchedAt = _tmp_8;
            }
            final String _tmpFeedInstrumentKey;
            _tmpFeedInstrumentKey = _cursor.getString(_cursorIndexOfFeedInstrumentKey);
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _item = new PriceEntity(_tmpInstrumentId,_tmpSource,_tmpAsOf,_tmpPrice,_tmpFetchedAt,_tmpFeedInstrumentKey,_tmpCurrency);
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
  public Object count(final Continuation<? super Integer> $completion) {
    final String _sql = "SELECT COUNT(*) FROM prices";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<Integer>() {
      @Override
      @NonNull
      public Integer call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final Integer _result;
          if (_cursor.moveToFirst()) {
            final int _tmp;
            _tmp = _cursor.getInt(0);
            _result = _tmp;
          } else {
            _result = 0;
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
  public Flow<List<PriceEntity>> observeAll() {
    final String _sql = "SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"prices"}, new Callable<List<PriceEntity>>() {
      @Override
      @NonNull
      public List<PriceEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfAsOf = CursorUtil.getColumnIndexOrThrow(_cursor, "as_of");
          final int _cursorIndexOfPrice = CursorUtil.getColumnIndexOrThrow(_cursor, "price");
          final int _cursorIndexOfFetchedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "fetched_at");
          final int _cursorIndexOfFeedInstrumentKey = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_instrument_key");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final List<PriceEntity> _result = new ArrayList<PriceEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final PriceEntity _item;
            final UUID _tmpInstrumentId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_1;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final LocalDate _tmpAsOf;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfAsOf)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfAsOf);
            }
            final LocalDate _tmp_3 = __converters.stringToLocalDate(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.LocalDate', but it was NULL.");
            } else {
              _tmpAsOf = _tmp_3;
            }
            final BigDecimal _tmpPrice;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPrice)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPrice);
            }
            final BigDecimal _tmp_5 = __converters.stringToBigDecimal(_tmp_4);
            if (_tmp_5 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.math.BigDecimal', but it was NULL.");
            } else {
              _tmpPrice = _tmp_5;
            }
            final Instant _tmpFetchedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfFetchedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfFetchedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpFetchedAt = _tmp_7;
            }
            final String _tmpFeedInstrumentKey;
            _tmpFeedInstrumentKey = _cursor.getString(_cursorIndexOfFeedInstrumentKey);
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _item = new PriceEntity(_tmpInstrumentId,_tmpSource,_tmpAsOf,_tmpPrice,_tmpFetchedAt,_tmpFeedInstrumentKey,_tmpCurrency);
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
  public Object getAllSnapshot(final Continuation<? super List<PriceEntity>> $completion) {
    final String _sql = "SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<PriceEntity>>() {
      @Override
      @NonNull
      public List<PriceEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfAsOf = CursorUtil.getColumnIndexOrThrow(_cursor, "as_of");
          final int _cursorIndexOfPrice = CursorUtil.getColumnIndexOrThrow(_cursor, "price");
          final int _cursorIndexOfFetchedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "fetched_at");
          final int _cursorIndexOfFeedInstrumentKey = CursorUtil.getColumnIndexOrThrow(_cursor, "feed_instrument_key");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final List<PriceEntity> _result = new ArrayList<PriceEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final PriceEntity _item;
            final UUID _tmpInstrumentId;
            final String _tmp;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_1;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final LocalDate _tmpAsOf;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfAsOf)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfAsOf);
            }
            final LocalDate _tmp_3 = __converters.stringToLocalDate(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.LocalDate', but it was NULL.");
            } else {
              _tmpAsOf = _tmp_3;
            }
            final BigDecimal _tmpPrice;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPrice)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPrice);
            }
            final BigDecimal _tmp_5 = __converters.stringToBigDecimal(_tmp_4);
            if (_tmp_5 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.math.BigDecimal', but it was NULL.");
            } else {
              _tmpPrice = _tmp_5;
            }
            final Instant _tmpFetchedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfFetchedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfFetchedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpFetchedAt = _tmp_7;
            }
            final String _tmpFeedInstrumentKey;
            _tmpFeedInstrumentKey = _cursor.getString(_cursorIndexOfFeedInstrumentKey);
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _item = new PriceEntity(_tmpInstrumentId,_tmpSource,_tmpAsOf,_tmpPrice,_tmpFetchedAt,_tmpFeedInstrumentKey,_tmpCurrency);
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
