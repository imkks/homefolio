package com.homefolio.database;

import android.database.Cursor;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.room.CoroutinesRoom;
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
import java.lang.Integer;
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
public final class RequestLogDao_Impl implements RequestLogDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<RequestLogEntity> __insertionAdapterOfRequestLogEntity;

  private final Converters __converters = new Converters();

  private final SharedSQLiteStatement __preparedStmtOfPruneToNewest;

  private final SharedSQLiteStatement __preparedStmtOfWipeAllRequestLog;

  public RequestLogDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfRequestLogEntity = new EntityInsertionAdapter<RequestLogEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR ABORT INTO `request_log` (`id`,`timestamp`,`source`,`purpose`,`identifiers_sent`,`response_bytes`,`outcome`,`http_status`) VALUES (?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final RequestLogEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final Long _tmp_1 = __converters.instantToEpochMilli(entity.getTimestamp());
        if (_tmp_1 == null) {
          statement.bindNull(2);
        } else {
          statement.bindLong(2, _tmp_1);
        }
        statement.bindString(3, entity.getSource());
        statement.bindString(4, entity.getPurpose());
        statement.bindString(5, entity.getIdentifiersSent());
        statement.bindLong(6, entity.getResponseBytes());
        statement.bindString(7, entity.getOutcome());
        if (entity.getHttpStatus() == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, entity.getHttpStatus());
        }
      }
    };
    this.__preparedStmtOfPruneToNewest = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "\n"
                + "        DELETE FROM request_log\n"
                + "        WHERE id NOT IN (SELECT id FROM request_log ORDER BY timestamp DESC, id DESC LIMIT ?)\n"
                + "        ";
        return _query;
      }
    };
    this.__preparedStmtOfWipeAllRequestLog = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM request_log";
        return _query;
      }
    };
  }

  @Override
  public Object insert(final RequestLogEntity entry, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfRequestLogEntity.insert(entry);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object pruneToNewest(final int keep, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfPruneToNewest.acquire();
        int _argIndex = 1;
        _stmt.bindLong(_argIndex, keep);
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
          __preparedStmtOfPruneToNewest.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllRequestLog(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllRequestLog.acquire();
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
          __preparedStmtOfWipeAllRequestLog.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<RequestLogEntity>> observeRecent(final int limit) {
    final String _sql = "SELECT * FROM request_log ORDER BY timestamp DESC, id DESC LIMIT ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindLong(_argIndex, limit);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"request_log"}, new Callable<List<RequestLogEntity>>() {
      @Override
      @NonNull
      public List<RequestLogEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfTimestamp = CursorUtil.getColumnIndexOrThrow(_cursor, "timestamp");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfPurpose = CursorUtil.getColumnIndexOrThrow(_cursor, "purpose");
          final int _cursorIndexOfIdentifiersSent = CursorUtil.getColumnIndexOrThrow(_cursor, "identifiers_sent");
          final int _cursorIndexOfResponseBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "response_bytes");
          final int _cursorIndexOfOutcome = CursorUtil.getColumnIndexOrThrow(_cursor, "outcome");
          final int _cursorIndexOfHttpStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "http_status");
          final List<RequestLogEntity> _result = new ArrayList<RequestLogEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final RequestLogEntity _item;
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
            final Instant _tmpTimestamp;
            final Long _tmp_2;
            if (_cursor.isNull(_cursorIndexOfTimestamp)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getLong(_cursorIndexOfTimestamp);
            }
            final Instant _tmp_3 = __converters.epochMilliToInstant(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpTimestamp = _tmp_3;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final String _tmpPurpose;
            _tmpPurpose = _cursor.getString(_cursorIndexOfPurpose);
            final String _tmpIdentifiersSent;
            _tmpIdentifiersSent = _cursor.getString(_cursorIndexOfIdentifiersSent);
            final long _tmpResponseBytes;
            _tmpResponseBytes = _cursor.getLong(_cursorIndexOfResponseBytes);
            final String _tmpOutcome;
            _tmpOutcome = _cursor.getString(_cursorIndexOfOutcome);
            final Integer _tmpHttpStatus;
            if (_cursor.isNull(_cursorIndexOfHttpStatus)) {
              _tmpHttpStatus = null;
            } else {
              _tmpHttpStatus = _cursor.getInt(_cursorIndexOfHttpStatus);
            }
            _item = new RequestLogEntity(_tmpId,_tmpTimestamp,_tmpSource,_tmpPurpose,_tmpIdentifiersSent,_tmpResponseBytes,_tmpOutcome,_tmpHttpStatus);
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
  public Flow<List<RequestLogEntity>> observeRecentForSource(final String source, final int limit) {
    final String _sql = "SELECT * FROM request_log WHERE source = ? ORDER BY timestamp DESC, id DESC LIMIT ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, source);
    _argIndex = 2;
    _statement.bindLong(_argIndex, limit);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"request_log"}, new Callable<List<RequestLogEntity>>() {
      @Override
      @NonNull
      public List<RequestLogEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfTimestamp = CursorUtil.getColumnIndexOrThrow(_cursor, "timestamp");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfPurpose = CursorUtil.getColumnIndexOrThrow(_cursor, "purpose");
          final int _cursorIndexOfIdentifiersSent = CursorUtil.getColumnIndexOrThrow(_cursor, "identifiers_sent");
          final int _cursorIndexOfResponseBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "response_bytes");
          final int _cursorIndexOfOutcome = CursorUtil.getColumnIndexOrThrow(_cursor, "outcome");
          final int _cursorIndexOfHttpStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "http_status");
          final List<RequestLogEntity> _result = new ArrayList<RequestLogEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final RequestLogEntity _item;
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
            final Instant _tmpTimestamp;
            final Long _tmp_2;
            if (_cursor.isNull(_cursorIndexOfTimestamp)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getLong(_cursorIndexOfTimestamp);
            }
            final Instant _tmp_3 = __converters.epochMilliToInstant(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpTimestamp = _tmp_3;
            }
            final String _tmpSource;
            _tmpSource = _cursor.getString(_cursorIndexOfSource);
            final String _tmpPurpose;
            _tmpPurpose = _cursor.getString(_cursorIndexOfPurpose);
            final String _tmpIdentifiersSent;
            _tmpIdentifiersSent = _cursor.getString(_cursorIndexOfIdentifiersSent);
            final long _tmpResponseBytes;
            _tmpResponseBytes = _cursor.getLong(_cursorIndexOfResponseBytes);
            final String _tmpOutcome;
            _tmpOutcome = _cursor.getString(_cursorIndexOfOutcome);
            final Integer _tmpHttpStatus;
            if (_cursor.isNull(_cursorIndexOfHttpStatus)) {
              _tmpHttpStatus = null;
            } else {
              _tmpHttpStatus = _cursor.getInt(_cursorIndexOfHttpStatus);
            }
            _item = new RequestLogEntity(_tmpId,_tmpTimestamp,_tmpSource,_tmpPurpose,_tmpIdentifiersSent,_tmpResponseBytes,_tmpOutcome,_tmpHttpStatus);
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
  public Object totalResponseBytes(final Continuation<? super Long> $completion) {
    final String _sql = "SELECT COALESCE(SUM(response_bytes), 0) FROM request_log";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<Long>() {
      @Override
      @NonNull
      public Long call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final Long _result;
          if (_cursor.moveToFirst()) {
            final long _tmp;
            _tmp = _cursor.getLong(0);
            _result = _tmp;
          } else {
            _result = 0L;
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
