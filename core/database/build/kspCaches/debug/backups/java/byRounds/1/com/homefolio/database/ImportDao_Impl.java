package com.homefolio.database;

import android.database.Cursor;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.CoroutinesRoom;
import androidx.room.EntityInsertionAdapter;
import androidx.room.RoomDatabase;
import androidx.room.RoomSQLiteQuery;
import androidx.room.SharedSQLiteStatement;
import androidx.room.util.CursorUtil;
import androidx.room.util.DBUtil;
import androidx.sqlite.db.SupportSQLiteStatement;
import com.homefolio.model.EventSource;
import com.homefolio.model.QualityReason;
import com.homefolio.model.QualityState;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import javax.annotation.processing.Generated;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.flow.Flow;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class ImportDao_Impl implements ImportDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<ImportEntity> __insertionAdapterOfImportEntity;

  private final Converters __converters = new Converters();

  private final EntityInsertionAdapter<ImportItemEntity> __insertionAdapterOfImportItemEntity;

  private final SharedSQLiteStatement __preparedStmtOfMarkUndone;

  private final SharedSQLiteStatement __preparedStmtOfWipeAllImportItems;

  private final SharedSQLiteStatement __preparedStmtOfWipeAllImports;

  public ImportDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfImportEntity = new EntityInsertionAdapter<ImportEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR ABORT INTO `imports` (`id`,`source_kind`,`file_name_sanitised`,`file_hash`,`pan_masked`,`person_id`,`period_start`,`period_end`,`status`,`committed_at`,`undone_at`,`total_rows`,`new_count`,`duplicate_count`,`conflict_count`,`skipped_rows`,`warnings`) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final ImportEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        statement.bindString(2, entity.getSourceKind());
        if (entity.getFileNameSanitised() == null) {
          statement.bindNull(3);
        } else {
          statement.bindString(3, entity.getFileNameSanitised());
        }
        if (entity.getFileHash() == null) {
          statement.bindNull(4);
        } else {
          statement.bindString(4, entity.getFileHash());
        }
        if (entity.getPanMasked() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getPanMasked());
        }
        final String _tmp_1 = __converters.uuidToString(entity.getPersonId());
        if (_tmp_1 == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, _tmp_1);
        }
        final String _tmp_2 = __converters.localDateToString(entity.getPeriodStart());
        if (_tmp_2 == null) {
          statement.bindNull(7);
        } else {
          statement.bindString(7, _tmp_2);
        }
        final String _tmp_3 = __converters.localDateToString(entity.getPeriodEnd());
        if (_tmp_3 == null) {
          statement.bindNull(8);
        } else {
          statement.bindString(8, _tmp_3);
        }
        final String _tmp_4 = __converters.importStatusToString(entity.getStatus());
        statement.bindString(9, _tmp_4);
        final Long _tmp_5 = __converters.instantToEpochMilli(entity.getCommittedAt());
        if (_tmp_5 == null) {
          statement.bindNull(10);
        } else {
          statement.bindLong(10, _tmp_5);
        }
        final Long _tmp_6 = __converters.instantToEpochMilli(entity.getUndoneAt());
        if (_tmp_6 == null) {
          statement.bindNull(11);
        } else {
          statement.bindLong(11, _tmp_6);
        }
        statement.bindLong(12, entity.getTotalRows());
        statement.bindLong(13, entity.getNewCount());
        statement.bindLong(14, entity.getDuplicateCount());
        statement.bindLong(15, entity.getConflictCount());
        statement.bindLong(16, entity.getSkippedRows());
        if (entity.getWarnings() == null) {
          statement.bindNull(17);
        } else {
          statement.bindString(17, entity.getWarnings());
        }
      }
    };
    this.__insertionAdapterOfImportItemEntity = new EntityInsertionAdapter<ImportItemEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR ABORT INTO `import_items` (`id`,`import_id`,`event_id`,`classification`,`source_row`,`external_id`,`dedup_key`,`occurrence_index`) VALUES (?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final ImportItemEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.uuidToString(entity.getImportId());
        if (_tmp_1 == null) {
          statement.bindNull(2);
        } else {
          statement.bindString(2, _tmp_1);
        }
        final String _tmp_2 = __converters.uuidToString(entity.getEventId());
        if (_tmp_2 == null) {
          statement.bindNull(3);
        } else {
          statement.bindString(3, _tmp_2);
        }
        statement.bindString(4, entity.getClassification());
        if (entity.getSourceRow() == null) {
          statement.bindNull(5);
        } else {
          statement.bindLong(5, entity.getSourceRow());
        }
        if (entity.getExternalId() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getExternalId());
        }
        if (entity.getDedupKey() == null) {
          statement.bindNull(7);
        } else {
          statement.bindString(7, entity.getDedupKey());
        }
        if (entity.getOccurrenceIndex() == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, entity.getOccurrenceIndex());
        }
      }
    };
    this.__preparedStmtOfMarkUndone = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE imports SET status = 'UNDONE', undone_at = ? WHERE id = ?";
        return _query;
      }
    };
    this.__preparedStmtOfWipeAllImportItems = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM import_items";
        return _query;
      }
    };
    this.__preparedStmtOfWipeAllImports = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM imports";
        return _query;
      }
    };
  }

  @Override
  public Object insertImport(final ImportEntity importBatch,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfImportEntity.insert(importBatch);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object insertItems(final List<ImportItemEntity> items,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfImportItemEntity.insert(items);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object markUndone(final UUID id, final Instant at,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfMarkUndone.acquire();
        int _argIndex = 1;
        final Long _tmp = __converters.instantToEpochMilli(at);
        if (_tmp == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindLong(_argIndex, _tmp);
        }
        _argIndex = 2;
        final String _tmp_1 = __converters.uuidToString(id);
        if (_tmp_1 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindString(_argIndex, _tmp_1);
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
          __preparedStmtOfMarkUndone.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllImportItems(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllImportItems.acquire();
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
          __preparedStmtOfWipeAllImportItems.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllImports(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllImports.acquire();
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
          __preparedStmtOfWipeAllImports.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<ImportEntity>> observeAll() {
    final String _sql = "SELECT * FROM imports ORDER BY committed_at DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"imports"}, new Callable<List<ImportEntity>>() {
      @Override
      @NonNull
      public List<ImportEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfSourceKind = CursorUtil.getColumnIndexOrThrow(_cursor, "source_kind");
          final int _cursorIndexOfFileNameSanitised = CursorUtil.getColumnIndexOrThrow(_cursor, "file_name_sanitised");
          final int _cursorIndexOfFileHash = CursorUtil.getColumnIndexOrThrow(_cursor, "file_hash");
          final int _cursorIndexOfPanMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "pan_masked");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfPeriodStart = CursorUtil.getColumnIndexOrThrow(_cursor, "period_start");
          final int _cursorIndexOfPeriodEnd = CursorUtil.getColumnIndexOrThrow(_cursor, "period_end");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfCommittedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "committed_at");
          final int _cursorIndexOfUndoneAt = CursorUtil.getColumnIndexOrThrow(_cursor, "undone_at");
          final int _cursorIndexOfTotalRows = CursorUtil.getColumnIndexOrThrow(_cursor, "total_rows");
          final int _cursorIndexOfNewCount = CursorUtil.getColumnIndexOrThrow(_cursor, "new_count");
          final int _cursorIndexOfDuplicateCount = CursorUtil.getColumnIndexOrThrow(_cursor, "duplicate_count");
          final int _cursorIndexOfConflictCount = CursorUtil.getColumnIndexOrThrow(_cursor, "conflict_count");
          final int _cursorIndexOfSkippedRows = CursorUtil.getColumnIndexOrThrow(_cursor, "skipped_rows");
          final int _cursorIndexOfWarnings = CursorUtil.getColumnIndexOrThrow(_cursor, "warnings");
          final List<ImportEntity> _result = new ArrayList<ImportEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportEntity _item;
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
            final String _tmpSourceKind;
            _tmpSourceKind = _cursor.getString(_cursorIndexOfSourceKind);
            final String _tmpFileNameSanitised;
            if (_cursor.isNull(_cursorIndexOfFileNameSanitised)) {
              _tmpFileNameSanitised = null;
            } else {
              _tmpFileNameSanitised = _cursor.getString(_cursorIndexOfFileNameSanitised);
            }
            final String _tmpFileHash;
            if (_cursor.isNull(_cursorIndexOfFileHash)) {
              _tmpFileHash = null;
            } else {
              _tmpFileHash = _cursor.getString(_cursorIndexOfFileHash);
            }
            final String _tmpPanMasked;
            if (_cursor.isNull(_cursorIndexOfPanMasked)) {
              _tmpPanMasked = null;
            } else {
              _tmpPanMasked = _cursor.getString(_cursorIndexOfPanMasked);
            }
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_2);
            final LocalDate _tmpPeriodStart;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPeriodStart)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPeriodStart);
            }
            _tmpPeriodStart = __converters.stringToLocalDate(_tmp_3);
            final LocalDate _tmpPeriodEnd;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPeriodEnd)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPeriodEnd);
            }
            _tmpPeriodEnd = __converters.stringToLocalDate(_tmp_4);
            final ImportStatus _tmpStatus;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfStatus);
            _tmpStatus = __converters.stringToImportStatus(_tmp_5);
            final Instant _tmpCommittedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCommittedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCommittedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCommittedAt = _tmp_7;
            }
            final Instant _tmpUndoneAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUndoneAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUndoneAt);
            }
            _tmpUndoneAt = __converters.epochMilliToInstant(_tmp_8);
            final int _tmpTotalRows;
            _tmpTotalRows = _cursor.getInt(_cursorIndexOfTotalRows);
            final int _tmpNewCount;
            _tmpNewCount = _cursor.getInt(_cursorIndexOfNewCount);
            final int _tmpDuplicateCount;
            _tmpDuplicateCount = _cursor.getInt(_cursorIndexOfDuplicateCount);
            final int _tmpConflictCount;
            _tmpConflictCount = _cursor.getInt(_cursorIndexOfConflictCount);
            final int _tmpSkippedRows;
            _tmpSkippedRows = _cursor.getInt(_cursorIndexOfSkippedRows);
            final String _tmpWarnings;
            if (_cursor.isNull(_cursorIndexOfWarnings)) {
              _tmpWarnings = null;
            } else {
              _tmpWarnings = _cursor.getString(_cursorIndexOfWarnings);
            }
            _item = new ImportEntity(_tmpId,_tmpSourceKind,_tmpFileNameSanitised,_tmpFileHash,_tmpPanMasked,_tmpPersonId,_tmpPeriodStart,_tmpPeriodEnd,_tmpStatus,_tmpCommittedAt,_tmpUndoneAt,_tmpTotalRows,_tmpNewCount,_tmpDuplicateCount,_tmpConflictCount,_tmpSkippedRows,_tmpWarnings);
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
  public Flow<List<ImportWithInsertedCount>> observeAllWithInsertedCount() {
    final String _sql = "\n"
            + "        SELECT i.*, COUNT(it.id) AS inserted_count FROM imports i\n"
            + "        LEFT JOIN import_items it\n"
            + "          ON it.import_id = i.id AND it.event_id IS NOT NULL\n"
            + "         AND it.classification IN ('NEW', 'CONFLICT')\n"
            + "        GROUP BY i.id\n"
            + "        ORDER BY i.committed_at DESC\n"
            + "        ";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"imports",
        "import_items"}, new Callable<List<ImportWithInsertedCount>>() {
      @Override
      @NonNull
      public List<ImportWithInsertedCount> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfSourceKind = CursorUtil.getColumnIndexOrThrow(_cursor, "source_kind");
          final int _cursorIndexOfFileNameSanitised = CursorUtil.getColumnIndexOrThrow(_cursor, "file_name_sanitised");
          final int _cursorIndexOfFileHash = CursorUtil.getColumnIndexOrThrow(_cursor, "file_hash");
          final int _cursorIndexOfPanMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "pan_masked");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfPeriodStart = CursorUtil.getColumnIndexOrThrow(_cursor, "period_start");
          final int _cursorIndexOfPeriodEnd = CursorUtil.getColumnIndexOrThrow(_cursor, "period_end");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfCommittedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "committed_at");
          final int _cursorIndexOfUndoneAt = CursorUtil.getColumnIndexOrThrow(_cursor, "undone_at");
          final int _cursorIndexOfTotalRows = CursorUtil.getColumnIndexOrThrow(_cursor, "total_rows");
          final int _cursorIndexOfNewCount = CursorUtil.getColumnIndexOrThrow(_cursor, "new_count");
          final int _cursorIndexOfDuplicateCount = CursorUtil.getColumnIndexOrThrow(_cursor, "duplicate_count");
          final int _cursorIndexOfConflictCount = CursorUtil.getColumnIndexOrThrow(_cursor, "conflict_count");
          final int _cursorIndexOfSkippedRows = CursorUtil.getColumnIndexOrThrow(_cursor, "skipped_rows");
          final int _cursorIndexOfWarnings = CursorUtil.getColumnIndexOrThrow(_cursor, "warnings");
          final int _cursorIndexOfInsertedCount = CursorUtil.getColumnIndexOrThrow(_cursor, "inserted_count");
          final List<ImportWithInsertedCount> _result = new ArrayList<ImportWithInsertedCount>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportWithInsertedCount _item;
            final int _tmpInsertedCount;
            _tmpInsertedCount = _cursor.getInt(_cursorIndexOfInsertedCount);
            final ImportEntity _tmpImportBatch;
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
            final String _tmpSourceKind;
            _tmpSourceKind = _cursor.getString(_cursorIndexOfSourceKind);
            final String _tmpFileNameSanitised;
            if (_cursor.isNull(_cursorIndexOfFileNameSanitised)) {
              _tmpFileNameSanitised = null;
            } else {
              _tmpFileNameSanitised = _cursor.getString(_cursorIndexOfFileNameSanitised);
            }
            final String _tmpFileHash;
            if (_cursor.isNull(_cursorIndexOfFileHash)) {
              _tmpFileHash = null;
            } else {
              _tmpFileHash = _cursor.getString(_cursorIndexOfFileHash);
            }
            final String _tmpPanMasked;
            if (_cursor.isNull(_cursorIndexOfPanMasked)) {
              _tmpPanMasked = null;
            } else {
              _tmpPanMasked = _cursor.getString(_cursorIndexOfPanMasked);
            }
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_2);
            final LocalDate _tmpPeriodStart;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPeriodStart)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPeriodStart);
            }
            _tmpPeriodStart = __converters.stringToLocalDate(_tmp_3);
            final LocalDate _tmpPeriodEnd;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPeriodEnd)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPeriodEnd);
            }
            _tmpPeriodEnd = __converters.stringToLocalDate(_tmp_4);
            final ImportStatus _tmpStatus;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfStatus);
            _tmpStatus = __converters.stringToImportStatus(_tmp_5);
            final Instant _tmpCommittedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCommittedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCommittedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCommittedAt = _tmp_7;
            }
            final Instant _tmpUndoneAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUndoneAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUndoneAt);
            }
            _tmpUndoneAt = __converters.epochMilliToInstant(_tmp_8);
            final int _tmpTotalRows;
            _tmpTotalRows = _cursor.getInt(_cursorIndexOfTotalRows);
            final int _tmpNewCount;
            _tmpNewCount = _cursor.getInt(_cursorIndexOfNewCount);
            final int _tmpDuplicateCount;
            _tmpDuplicateCount = _cursor.getInt(_cursorIndexOfDuplicateCount);
            final int _tmpConflictCount;
            _tmpConflictCount = _cursor.getInt(_cursorIndexOfConflictCount);
            final int _tmpSkippedRows;
            _tmpSkippedRows = _cursor.getInt(_cursorIndexOfSkippedRows);
            final String _tmpWarnings;
            if (_cursor.isNull(_cursorIndexOfWarnings)) {
              _tmpWarnings = null;
            } else {
              _tmpWarnings = _cursor.getString(_cursorIndexOfWarnings);
            }
            _tmpImportBatch = new ImportEntity(_tmpId,_tmpSourceKind,_tmpFileNameSanitised,_tmpFileHash,_tmpPanMasked,_tmpPersonId,_tmpPeriodStart,_tmpPeriodEnd,_tmpStatus,_tmpCommittedAt,_tmpUndoneAt,_tmpTotalRows,_tmpNewCount,_tmpDuplicateCount,_tmpConflictCount,_tmpSkippedRows,_tmpWarnings);
            _item = new ImportWithInsertedCount(_tmpImportBatch,_tmpInsertedCount);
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
  public Object getById(final UUID id, final Continuation<? super ImportEntity> $completion) {
    final String _sql = "SELECT * FROM imports WHERE id = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(id);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<ImportEntity>() {
      @Override
      @Nullable
      public ImportEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfSourceKind = CursorUtil.getColumnIndexOrThrow(_cursor, "source_kind");
          final int _cursorIndexOfFileNameSanitised = CursorUtil.getColumnIndexOrThrow(_cursor, "file_name_sanitised");
          final int _cursorIndexOfFileHash = CursorUtil.getColumnIndexOrThrow(_cursor, "file_hash");
          final int _cursorIndexOfPanMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "pan_masked");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfPeriodStart = CursorUtil.getColumnIndexOrThrow(_cursor, "period_start");
          final int _cursorIndexOfPeriodEnd = CursorUtil.getColumnIndexOrThrow(_cursor, "period_end");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfCommittedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "committed_at");
          final int _cursorIndexOfUndoneAt = CursorUtil.getColumnIndexOrThrow(_cursor, "undone_at");
          final int _cursorIndexOfTotalRows = CursorUtil.getColumnIndexOrThrow(_cursor, "total_rows");
          final int _cursorIndexOfNewCount = CursorUtil.getColumnIndexOrThrow(_cursor, "new_count");
          final int _cursorIndexOfDuplicateCount = CursorUtil.getColumnIndexOrThrow(_cursor, "duplicate_count");
          final int _cursorIndexOfConflictCount = CursorUtil.getColumnIndexOrThrow(_cursor, "conflict_count");
          final int _cursorIndexOfSkippedRows = CursorUtil.getColumnIndexOrThrow(_cursor, "skipped_rows");
          final int _cursorIndexOfWarnings = CursorUtil.getColumnIndexOrThrow(_cursor, "warnings");
          final ImportEntity _result;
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
            final String _tmpSourceKind;
            _tmpSourceKind = _cursor.getString(_cursorIndexOfSourceKind);
            final String _tmpFileNameSanitised;
            if (_cursor.isNull(_cursorIndexOfFileNameSanitised)) {
              _tmpFileNameSanitised = null;
            } else {
              _tmpFileNameSanitised = _cursor.getString(_cursorIndexOfFileNameSanitised);
            }
            final String _tmpFileHash;
            if (_cursor.isNull(_cursorIndexOfFileHash)) {
              _tmpFileHash = null;
            } else {
              _tmpFileHash = _cursor.getString(_cursorIndexOfFileHash);
            }
            final String _tmpPanMasked;
            if (_cursor.isNull(_cursorIndexOfPanMasked)) {
              _tmpPanMasked = null;
            } else {
              _tmpPanMasked = _cursor.getString(_cursorIndexOfPanMasked);
            }
            final UUID _tmpPersonId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_3);
            final LocalDate _tmpPeriodStart;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPeriodStart)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPeriodStart);
            }
            _tmpPeriodStart = __converters.stringToLocalDate(_tmp_4);
            final LocalDate _tmpPeriodEnd;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfPeriodEnd)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfPeriodEnd);
            }
            _tmpPeriodEnd = __converters.stringToLocalDate(_tmp_5);
            final ImportStatus _tmpStatus;
            final String _tmp_6;
            _tmp_6 = _cursor.getString(_cursorIndexOfStatus);
            _tmpStatus = __converters.stringToImportStatus(_tmp_6);
            final Instant _tmpCommittedAt;
            final Long _tmp_7;
            if (_cursor.isNull(_cursorIndexOfCommittedAt)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getLong(_cursorIndexOfCommittedAt);
            }
            final Instant _tmp_8 = __converters.epochMilliToInstant(_tmp_7);
            if (_tmp_8 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCommittedAt = _tmp_8;
            }
            final Instant _tmpUndoneAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfUndoneAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfUndoneAt);
            }
            _tmpUndoneAt = __converters.epochMilliToInstant(_tmp_9);
            final int _tmpTotalRows;
            _tmpTotalRows = _cursor.getInt(_cursorIndexOfTotalRows);
            final int _tmpNewCount;
            _tmpNewCount = _cursor.getInt(_cursorIndexOfNewCount);
            final int _tmpDuplicateCount;
            _tmpDuplicateCount = _cursor.getInt(_cursorIndexOfDuplicateCount);
            final int _tmpConflictCount;
            _tmpConflictCount = _cursor.getInt(_cursorIndexOfConflictCount);
            final int _tmpSkippedRows;
            _tmpSkippedRows = _cursor.getInt(_cursorIndexOfSkippedRows);
            final String _tmpWarnings;
            if (_cursor.isNull(_cursorIndexOfWarnings)) {
              _tmpWarnings = null;
            } else {
              _tmpWarnings = _cursor.getString(_cursorIndexOfWarnings);
            }
            _result = new ImportEntity(_tmpId,_tmpSourceKind,_tmpFileNameSanitised,_tmpFileHash,_tmpPanMasked,_tmpPersonId,_tmpPeriodStart,_tmpPeriodEnd,_tmpStatus,_tmpCommittedAt,_tmpUndoneAt,_tmpTotalRows,_tmpNewCount,_tmpDuplicateCount,_tmpConflictCount,_tmpSkippedRows,_tmpWarnings);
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
  public Object findByFileHash(final String fileHash,
      final Continuation<? super List<ImportEntity>> $completion) {
    final String _sql = "SELECT * FROM imports WHERE file_hash = ? ORDER BY committed_at DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, fileHash);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<ImportEntity>>() {
      @Override
      @NonNull
      public List<ImportEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfSourceKind = CursorUtil.getColumnIndexOrThrow(_cursor, "source_kind");
          final int _cursorIndexOfFileNameSanitised = CursorUtil.getColumnIndexOrThrow(_cursor, "file_name_sanitised");
          final int _cursorIndexOfFileHash = CursorUtil.getColumnIndexOrThrow(_cursor, "file_hash");
          final int _cursorIndexOfPanMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "pan_masked");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfPeriodStart = CursorUtil.getColumnIndexOrThrow(_cursor, "period_start");
          final int _cursorIndexOfPeriodEnd = CursorUtil.getColumnIndexOrThrow(_cursor, "period_end");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfCommittedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "committed_at");
          final int _cursorIndexOfUndoneAt = CursorUtil.getColumnIndexOrThrow(_cursor, "undone_at");
          final int _cursorIndexOfTotalRows = CursorUtil.getColumnIndexOrThrow(_cursor, "total_rows");
          final int _cursorIndexOfNewCount = CursorUtil.getColumnIndexOrThrow(_cursor, "new_count");
          final int _cursorIndexOfDuplicateCount = CursorUtil.getColumnIndexOrThrow(_cursor, "duplicate_count");
          final int _cursorIndexOfConflictCount = CursorUtil.getColumnIndexOrThrow(_cursor, "conflict_count");
          final int _cursorIndexOfSkippedRows = CursorUtil.getColumnIndexOrThrow(_cursor, "skipped_rows");
          final int _cursorIndexOfWarnings = CursorUtil.getColumnIndexOrThrow(_cursor, "warnings");
          final List<ImportEntity> _result = new ArrayList<ImportEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportEntity _item;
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
            final String _tmpSourceKind;
            _tmpSourceKind = _cursor.getString(_cursorIndexOfSourceKind);
            final String _tmpFileNameSanitised;
            if (_cursor.isNull(_cursorIndexOfFileNameSanitised)) {
              _tmpFileNameSanitised = null;
            } else {
              _tmpFileNameSanitised = _cursor.getString(_cursorIndexOfFileNameSanitised);
            }
            final String _tmpFileHash;
            if (_cursor.isNull(_cursorIndexOfFileHash)) {
              _tmpFileHash = null;
            } else {
              _tmpFileHash = _cursor.getString(_cursorIndexOfFileHash);
            }
            final String _tmpPanMasked;
            if (_cursor.isNull(_cursorIndexOfPanMasked)) {
              _tmpPanMasked = null;
            } else {
              _tmpPanMasked = _cursor.getString(_cursorIndexOfPanMasked);
            }
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_2);
            final LocalDate _tmpPeriodStart;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPeriodStart)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPeriodStart);
            }
            _tmpPeriodStart = __converters.stringToLocalDate(_tmp_3);
            final LocalDate _tmpPeriodEnd;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPeriodEnd)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPeriodEnd);
            }
            _tmpPeriodEnd = __converters.stringToLocalDate(_tmp_4);
            final ImportStatus _tmpStatus;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfStatus);
            _tmpStatus = __converters.stringToImportStatus(_tmp_5);
            final Instant _tmpCommittedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCommittedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCommittedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCommittedAt = _tmp_7;
            }
            final Instant _tmpUndoneAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUndoneAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUndoneAt);
            }
            _tmpUndoneAt = __converters.epochMilliToInstant(_tmp_8);
            final int _tmpTotalRows;
            _tmpTotalRows = _cursor.getInt(_cursorIndexOfTotalRows);
            final int _tmpNewCount;
            _tmpNewCount = _cursor.getInt(_cursorIndexOfNewCount);
            final int _tmpDuplicateCount;
            _tmpDuplicateCount = _cursor.getInt(_cursorIndexOfDuplicateCount);
            final int _tmpConflictCount;
            _tmpConflictCount = _cursor.getInt(_cursorIndexOfConflictCount);
            final int _tmpSkippedRows;
            _tmpSkippedRows = _cursor.getInt(_cursorIndexOfSkippedRows);
            final String _tmpWarnings;
            if (_cursor.isNull(_cursorIndexOfWarnings)) {
              _tmpWarnings = null;
            } else {
              _tmpWarnings = _cursor.getString(_cursorIndexOfWarnings);
            }
            _item = new ImportEntity(_tmpId,_tmpSourceKind,_tmpFileNameSanitised,_tmpFileHash,_tmpPanMasked,_tmpPersonId,_tmpPeriodStart,_tmpPeriodEnd,_tmpStatus,_tmpCommittedAt,_tmpUndoneAt,_tmpTotalRows,_tmpNewCount,_tmpDuplicateCount,_tmpConflictCount,_tmpSkippedRows,_tmpWarnings);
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
  public Object itemsForImport(final UUID importId,
      final Continuation<? super List<ImportItemEntity>> $completion) {
    final String _sql = "SELECT * FROM import_items WHERE import_id = ? ORDER BY source_row ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(importId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<ImportItemEntity>>() {
      @Override
      @NonNull
      public List<ImportItemEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfImportId = CursorUtil.getColumnIndexOrThrow(_cursor, "import_id");
          final int _cursorIndexOfEventId = CursorUtil.getColumnIndexOrThrow(_cursor, "event_id");
          final int _cursorIndexOfClassification = CursorUtil.getColumnIndexOrThrow(_cursor, "classification");
          final int _cursorIndexOfSourceRow = CursorUtil.getColumnIndexOrThrow(_cursor, "source_row");
          final int _cursorIndexOfExternalId = CursorUtil.getColumnIndexOrThrow(_cursor, "external_id");
          final int _cursorIndexOfDedupKey = CursorUtil.getColumnIndexOrThrow(_cursor, "dedup_key");
          final int _cursorIndexOfOccurrenceIndex = CursorUtil.getColumnIndexOrThrow(_cursor, "occurrence_index");
          final List<ImportItemEntity> _result = new ArrayList<ImportItemEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportItemEntity _item;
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
            final UUID _tmpImportId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfImportId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpImportId = _tmp_4;
            }
            final UUID _tmpEventId;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfEventId)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfEventId);
            }
            _tmpEventId = __converters.stringToUuid(_tmp_5);
            final String _tmpClassification;
            _tmpClassification = _cursor.getString(_cursorIndexOfClassification);
            final Integer _tmpSourceRow;
            if (_cursor.isNull(_cursorIndexOfSourceRow)) {
              _tmpSourceRow = null;
            } else {
              _tmpSourceRow = _cursor.getInt(_cursorIndexOfSourceRow);
            }
            final String _tmpExternalId;
            if (_cursor.isNull(_cursorIndexOfExternalId)) {
              _tmpExternalId = null;
            } else {
              _tmpExternalId = _cursor.getString(_cursorIndexOfExternalId);
            }
            final String _tmpDedupKey;
            if (_cursor.isNull(_cursorIndexOfDedupKey)) {
              _tmpDedupKey = null;
            } else {
              _tmpDedupKey = _cursor.getString(_cursorIndexOfDedupKey);
            }
            final Integer _tmpOccurrenceIndex;
            if (_cursor.isNull(_cursorIndexOfOccurrenceIndex)) {
              _tmpOccurrenceIndex = null;
            } else {
              _tmpOccurrenceIndex = _cursor.getInt(_cursorIndexOfOccurrenceIndex);
            }
            _item = new ImportItemEntity(_tmpId,_tmpImportId,_tmpEventId,_tmpClassification,_tmpSourceRow,_tmpExternalId,_tmpDedupKey,_tmpOccurrenceIndex);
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
  public Object getAllSnapshot(final Continuation<? super List<ImportEntity>> $completion) {
    final String _sql = "SELECT * FROM imports ORDER BY committed_at ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<ImportEntity>>() {
      @Override
      @NonNull
      public List<ImportEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfSourceKind = CursorUtil.getColumnIndexOrThrow(_cursor, "source_kind");
          final int _cursorIndexOfFileNameSanitised = CursorUtil.getColumnIndexOrThrow(_cursor, "file_name_sanitised");
          final int _cursorIndexOfFileHash = CursorUtil.getColumnIndexOrThrow(_cursor, "file_hash");
          final int _cursorIndexOfPanMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "pan_masked");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfPeriodStart = CursorUtil.getColumnIndexOrThrow(_cursor, "period_start");
          final int _cursorIndexOfPeriodEnd = CursorUtil.getColumnIndexOrThrow(_cursor, "period_end");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfCommittedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "committed_at");
          final int _cursorIndexOfUndoneAt = CursorUtil.getColumnIndexOrThrow(_cursor, "undone_at");
          final int _cursorIndexOfTotalRows = CursorUtil.getColumnIndexOrThrow(_cursor, "total_rows");
          final int _cursorIndexOfNewCount = CursorUtil.getColumnIndexOrThrow(_cursor, "new_count");
          final int _cursorIndexOfDuplicateCount = CursorUtil.getColumnIndexOrThrow(_cursor, "duplicate_count");
          final int _cursorIndexOfConflictCount = CursorUtil.getColumnIndexOrThrow(_cursor, "conflict_count");
          final int _cursorIndexOfSkippedRows = CursorUtil.getColumnIndexOrThrow(_cursor, "skipped_rows");
          final int _cursorIndexOfWarnings = CursorUtil.getColumnIndexOrThrow(_cursor, "warnings");
          final List<ImportEntity> _result = new ArrayList<ImportEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportEntity _item;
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
            final String _tmpSourceKind;
            _tmpSourceKind = _cursor.getString(_cursorIndexOfSourceKind);
            final String _tmpFileNameSanitised;
            if (_cursor.isNull(_cursorIndexOfFileNameSanitised)) {
              _tmpFileNameSanitised = null;
            } else {
              _tmpFileNameSanitised = _cursor.getString(_cursorIndexOfFileNameSanitised);
            }
            final String _tmpFileHash;
            if (_cursor.isNull(_cursorIndexOfFileHash)) {
              _tmpFileHash = null;
            } else {
              _tmpFileHash = _cursor.getString(_cursorIndexOfFileHash);
            }
            final String _tmpPanMasked;
            if (_cursor.isNull(_cursorIndexOfPanMasked)) {
              _tmpPanMasked = null;
            } else {
              _tmpPanMasked = _cursor.getString(_cursorIndexOfPanMasked);
            }
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_2);
            final LocalDate _tmpPeriodStart;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPeriodStart)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPeriodStart);
            }
            _tmpPeriodStart = __converters.stringToLocalDate(_tmp_3);
            final LocalDate _tmpPeriodEnd;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfPeriodEnd)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfPeriodEnd);
            }
            _tmpPeriodEnd = __converters.stringToLocalDate(_tmp_4);
            final ImportStatus _tmpStatus;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfStatus);
            _tmpStatus = __converters.stringToImportStatus(_tmp_5);
            final Instant _tmpCommittedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCommittedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCommittedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCommittedAt = _tmp_7;
            }
            final Instant _tmpUndoneAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUndoneAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUndoneAt);
            }
            _tmpUndoneAt = __converters.epochMilliToInstant(_tmp_8);
            final int _tmpTotalRows;
            _tmpTotalRows = _cursor.getInt(_cursorIndexOfTotalRows);
            final int _tmpNewCount;
            _tmpNewCount = _cursor.getInt(_cursorIndexOfNewCount);
            final int _tmpDuplicateCount;
            _tmpDuplicateCount = _cursor.getInt(_cursorIndexOfDuplicateCount);
            final int _tmpConflictCount;
            _tmpConflictCount = _cursor.getInt(_cursorIndexOfConflictCount);
            final int _tmpSkippedRows;
            _tmpSkippedRows = _cursor.getInt(_cursorIndexOfSkippedRows);
            final String _tmpWarnings;
            if (_cursor.isNull(_cursorIndexOfWarnings)) {
              _tmpWarnings = null;
            } else {
              _tmpWarnings = _cursor.getString(_cursorIndexOfWarnings);
            }
            _item = new ImportEntity(_tmpId,_tmpSourceKind,_tmpFileNameSanitised,_tmpFileHash,_tmpPanMasked,_tmpPersonId,_tmpPeriodStart,_tmpPeriodEnd,_tmpStatus,_tmpCommittedAt,_tmpUndoneAt,_tmpTotalRows,_tmpNewCount,_tmpDuplicateCount,_tmpConflictCount,_tmpSkippedRows,_tmpWarnings);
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
  public Object getAllItemsSnapshot(
      final Continuation<? super List<ImportItemEntity>> $completion) {
    final String _sql = "SELECT * FROM import_items ORDER BY import_id ASC, source_row ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<ImportItemEntity>>() {
      @Override
      @NonNull
      public List<ImportItemEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfImportId = CursorUtil.getColumnIndexOrThrow(_cursor, "import_id");
          final int _cursorIndexOfEventId = CursorUtil.getColumnIndexOrThrow(_cursor, "event_id");
          final int _cursorIndexOfClassification = CursorUtil.getColumnIndexOrThrow(_cursor, "classification");
          final int _cursorIndexOfSourceRow = CursorUtil.getColumnIndexOrThrow(_cursor, "source_row");
          final int _cursorIndexOfExternalId = CursorUtil.getColumnIndexOrThrow(_cursor, "external_id");
          final int _cursorIndexOfDedupKey = CursorUtil.getColumnIndexOrThrow(_cursor, "dedup_key");
          final int _cursorIndexOfOccurrenceIndex = CursorUtil.getColumnIndexOrThrow(_cursor, "occurrence_index");
          final List<ImportItemEntity> _result = new ArrayList<ImportItemEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ImportItemEntity _item;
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
            final UUID _tmpImportId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfImportId);
            }
            final UUID _tmp_3 = __converters.stringToUuid(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpImportId = _tmp_3;
            }
            final UUID _tmpEventId;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfEventId)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfEventId);
            }
            _tmpEventId = __converters.stringToUuid(_tmp_4);
            final String _tmpClassification;
            _tmpClassification = _cursor.getString(_cursorIndexOfClassification);
            final Integer _tmpSourceRow;
            if (_cursor.isNull(_cursorIndexOfSourceRow)) {
              _tmpSourceRow = null;
            } else {
              _tmpSourceRow = _cursor.getInt(_cursorIndexOfSourceRow);
            }
            final String _tmpExternalId;
            if (_cursor.isNull(_cursorIndexOfExternalId)) {
              _tmpExternalId = null;
            } else {
              _tmpExternalId = _cursor.getString(_cursorIndexOfExternalId);
            }
            final String _tmpDedupKey;
            if (_cursor.isNull(_cursorIndexOfDedupKey)) {
              _tmpDedupKey = null;
            } else {
              _tmpDedupKey = _cursor.getString(_cursorIndexOfDedupKey);
            }
            final Integer _tmpOccurrenceIndex;
            if (_cursor.isNull(_cursorIndexOfOccurrenceIndex)) {
              _tmpOccurrenceIndex = null;
            } else {
              _tmpOccurrenceIndex = _cursor.getInt(_cursorIndexOfOccurrenceIndex);
            }
            _item = new ImportItemEntity(_tmpId,_tmpImportId,_tmpEventId,_tmpClassification,_tmpSourceRow,_tmpExternalId,_tmpDedupKey,_tmpOccurrenceIndex);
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
  public Object undoableEvents(final UUID importId,
      final Continuation<? super List<LedgerEventEntity>> $completion) {
    final String _sql = "\n"
            + "        SELECT e.* FROM ledger_events e\n"
            + "        JOIN import_items i ON i.event_id = e.id\n"
            + "        WHERE i.import_id = ?\n"
            + "          AND i.classification IN ('NEW', 'CONFLICT')\n"
            + "          AND e.id NOT IN (SELECT reversal_of FROM ledger_events WHERE reversal_of IS NOT NULL)\n"
            + "        ORDER BY e.recorded_at ASC, e.id ASC\n"
            + "        ";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(importId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<LedgerEventEntity>>() {
      @Override
      @NonNull
      public List<LedgerEventEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfType = CursorUtil.getColumnIndexOrThrow(_cursor, "type");
          final int _cursorIndexOfAccountId = CursorUtil.getColumnIndexOrThrow(_cursor, "account_id");
          final int _cursorIndexOfInstrumentId = CursorUtil.getColumnIndexOrThrow(_cursor, "instrument_id");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfBusinessDate = CursorUtil.getColumnIndexOrThrow(_cursor, "business_date");
          final int _cursorIndexOfRecordedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "recorded_at");
          final int _cursorIndexOfDedupKey = CursorUtil.getColumnIndexOrThrow(_cursor, "dedup_key");
          final int _cursorIndexOfOccurrenceIndex = CursorUtil.getColumnIndexOrThrow(_cursor, "occurrence_index");
          final int _cursorIndexOfSource = CursorUtil.getColumnIndexOrThrow(_cursor, "source");
          final int _cursorIndexOfQualityState = CursorUtil.getColumnIndexOrThrow(_cursor, "quality_state");
          final int _cursorIndexOfQualityReasons = CursorUtil.getColumnIndexOrThrow(_cursor, "quality_reasons");
          final int _cursorIndexOfImportId = CursorUtil.getColumnIndexOrThrow(_cursor, "import_id");
          final int _cursorIndexOfReversalOf = CursorUtil.getColumnIndexOrThrow(_cursor, "reversal_of");
          final int _cursorIndexOfReversalReason = CursorUtil.getColumnIndexOrThrow(_cursor, "reversal_reason");
          final int _cursorIndexOfQuantity = CursorUtil.getColumnIndexOrThrow(_cursor, "quantity");
          final int _cursorIndexOfPricePerUnit = CursorUtil.getColumnIndexOrThrow(_cursor, "price_per_unit");
          final int _cursorIndexOfTotalCost = CursorUtil.getColumnIndexOrThrow(_cursor, "total_cost");
          final int _cursorIndexOfTotalProceeds = CursorUtil.getColumnIndexOrThrow(_cursor, "total_proceeds");
          final int _cursorIndexOfFees = CursorUtil.getColumnIndexOrThrow(_cursor, "fees");
          final int _cursorIndexOfAmount = CursorUtil.getColumnIndexOrThrow(_cursor, "amount");
          final int _cursorIndexOfQuantityHeld = CursorUtil.getColumnIndexOrThrow(_cursor, "quantity_held");
          final int _cursorIndexOfCostPerUnit = CursorUtil.getColumnIndexOrThrow(_cursor, "cost_per_unit");
          final int _cursorIndexOfAcquiredDate = CursorUtil.getColumnIndexOrThrow(_cursor, "acquired_date");
          final int _cursorIndexOfRatioNumerator = CursorUtil.getColumnIndexOrThrow(_cursor, "ratio_numerator");
          final int _cursorIndexOfRatioDenominator = CursorUtil.getColumnIndexOrThrow(_cursor, "ratio_denominator");
          final int _cursorIndexOfFromAccountId = CursorUtil.getColumnIndexOrThrow(_cursor, "from_account_id");
          final int _cursorIndexOfToAccountId = CursorUtil.getColumnIndexOrThrow(_cursor, "to_account_id");
          final int _cursorIndexOfDescription = CursorUtil.getColumnIndexOrThrow(_cursor, "description");
          final int _cursorIndexOfCurrency = CursorUtil.getColumnIndexOrThrow(_cursor, "currency");
          final List<LedgerEventEntity> _result = new ArrayList<LedgerEventEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final LedgerEventEntity _item;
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
            final LedgerEventType _tmpType;
            final String _tmp_3;
            _tmp_3 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToLedgerEventType(_tmp_3);
            final UUID _tmpAccountId;
            final String _tmp_4;
            if (_cursor.isNull(_cursorIndexOfAccountId)) {
              _tmp_4 = null;
            } else {
              _tmp_4 = _cursor.getString(_cursorIndexOfAccountId);
            }
            final UUID _tmp_5 = __converters.stringToUuid(_tmp_4);
            if (_tmp_5 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpAccountId = _tmp_5;
            }
            final UUID _tmpInstrumentId;
            final String _tmp_6;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_7 = __converters.stringToUuid(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_7;
            }
            final UUID _tmpPersonId;
            final String _tmp_8;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_8);
            final LocalDate _tmpBusinessDate;
            final String _tmp_9;
            if (_cursor.isNull(_cursorIndexOfBusinessDate)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getString(_cursorIndexOfBusinessDate);
            }
            _tmpBusinessDate = __converters.stringToLocalDate(_tmp_9);
            final Instant _tmpRecordedAt;
            final Long _tmp_10;
            if (_cursor.isNull(_cursorIndexOfRecordedAt)) {
              _tmp_10 = null;
            } else {
              _tmp_10 = _cursor.getLong(_cursorIndexOfRecordedAt);
            }
            final Instant _tmp_11 = __converters.epochMilliToInstant(_tmp_10);
            if (_tmp_11 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpRecordedAt = _tmp_11;
            }
            final String _tmpDedupKey;
            if (_cursor.isNull(_cursorIndexOfDedupKey)) {
              _tmpDedupKey = null;
            } else {
              _tmpDedupKey = _cursor.getString(_cursorIndexOfDedupKey);
            }
            final int _tmpOccurrenceIndex;
            _tmpOccurrenceIndex = _cursor.getInt(_cursorIndexOfOccurrenceIndex);
            final EventSource _tmpSource;
            final String _tmp_12;
            _tmp_12 = _cursor.getString(_cursorIndexOfSource);
            _tmpSource = __converters.stringToEventSource(_tmp_12);
            final QualityState _tmpQualityState;
            final String _tmp_13;
            _tmp_13 = _cursor.getString(_cursorIndexOfQualityState);
            _tmpQualityState = __converters.stringToQualityState(_tmp_13);
            final Set<QualityReason> _tmpQualityReasons;
            final String _tmp_14;
            _tmp_14 = _cursor.getString(_cursorIndexOfQualityReasons);
            _tmpQualityReasons = __converters.stringToQualityReasons(_tmp_14);
            final UUID _tmpImportId;
            final String _tmp_15;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_15 = null;
            } else {
              _tmp_15 = _cursor.getString(_cursorIndexOfImportId);
            }
            _tmpImportId = __converters.stringToUuid(_tmp_15);
            final UUID _tmpReversalOf;
            final String _tmp_16;
            if (_cursor.isNull(_cursorIndexOfReversalOf)) {
              _tmp_16 = null;
            } else {
              _tmp_16 = _cursor.getString(_cursorIndexOfReversalOf);
            }
            _tmpReversalOf = __converters.stringToUuid(_tmp_16);
            final String _tmpReversalReason;
            if (_cursor.isNull(_cursorIndexOfReversalReason)) {
              _tmpReversalReason = null;
            } else {
              _tmpReversalReason = _cursor.getString(_cursorIndexOfReversalReason);
            }
            final BigDecimal _tmpQuantity;
            final String _tmp_17;
            if (_cursor.isNull(_cursorIndexOfQuantity)) {
              _tmp_17 = null;
            } else {
              _tmp_17 = _cursor.getString(_cursorIndexOfQuantity);
            }
            _tmpQuantity = __converters.stringToBigDecimal(_tmp_17);
            final BigDecimal _tmpPricePerUnit;
            final String _tmp_18;
            if (_cursor.isNull(_cursorIndexOfPricePerUnit)) {
              _tmp_18 = null;
            } else {
              _tmp_18 = _cursor.getString(_cursorIndexOfPricePerUnit);
            }
            _tmpPricePerUnit = __converters.stringToBigDecimal(_tmp_18);
            final BigDecimal _tmpTotalCost;
            final String _tmp_19;
            if (_cursor.isNull(_cursorIndexOfTotalCost)) {
              _tmp_19 = null;
            } else {
              _tmp_19 = _cursor.getString(_cursorIndexOfTotalCost);
            }
            _tmpTotalCost = __converters.stringToBigDecimal(_tmp_19);
            final BigDecimal _tmpTotalProceeds;
            final String _tmp_20;
            if (_cursor.isNull(_cursorIndexOfTotalProceeds)) {
              _tmp_20 = null;
            } else {
              _tmp_20 = _cursor.getString(_cursorIndexOfTotalProceeds);
            }
            _tmpTotalProceeds = __converters.stringToBigDecimal(_tmp_20);
            final BigDecimal _tmpFees;
            final String _tmp_21;
            if (_cursor.isNull(_cursorIndexOfFees)) {
              _tmp_21 = null;
            } else {
              _tmp_21 = _cursor.getString(_cursorIndexOfFees);
            }
            _tmpFees = __converters.stringToBigDecimal(_tmp_21);
            final BigDecimal _tmpAmount;
            final String _tmp_22;
            if (_cursor.isNull(_cursorIndexOfAmount)) {
              _tmp_22 = null;
            } else {
              _tmp_22 = _cursor.getString(_cursorIndexOfAmount);
            }
            _tmpAmount = __converters.stringToBigDecimal(_tmp_22);
            final BigDecimal _tmpQuantityHeld;
            final String _tmp_23;
            if (_cursor.isNull(_cursorIndexOfQuantityHeld)) {
              _tmp_23 = null;
            } else {
              _tmp_23 = _cursor.getString(_cursorIndexOfQuantityHeld);
            }
            _tmpQuantityHeld = __converters.stringToBigDecimal(_tmp_23);
            final BigDecimal _tmpCostPerUnit;
            final String _tmp_24;
            if (_cursor.isNull(_cursorIndexOfCostPerUnit)) {
              _tmp_24 = null;
            } else {
              _tmp_24 = _cursor.getString(_cursorIndexOfCostPerUnit);
            }
            _tmpCostPerUnit = __converters.stringToBigDecimal(_tmp_24);
            final LocalDate _tmpAcquiredDate;
            final String _tmp_25;
            if (_cursor.isNull(_cursorIndexOfAcquiredDate)) {
              _tmp_25 = null;
            } else {
              _tmp_25 = _cursor.getString(_cursorIndexOfAcquiredDate);
            }
            _tmpAcquiredDate = __converters.stringToLocalDate(_tmp_25);
            final Integer _tmpRatioNumerator;
            if (_cursor.isNull(_cursorIndexOfRatioNumerator)) {
              _tmpRatioNumerator = null;
            } else {
              _tmpRatioNumerator = _cursor.getInt(_cursorIndexOfRatioNumerator);
            }
            final Integer _tmpRatioDenominator;
            if (_cursor.isNull(_cursorIndexOfRatioDenominator)) {
              _tmpRatioDenominator = null;
            } else {
              _tmpRatioDenominator = _cursor.getInt(_cursorIndexOfRatioDenominator);
            }
            final UUID _tmpFromAccountId;
            final String _tmp_26;
            if (_cursor.isNull(_cursorIndexOfFromAccountId)) {
              _tmp_26 = null;
            } else {
              _tmp_26 = _cursor.getString(_cursorIndexOfFromAccountId);
            }
            _tmpFromAccountId = __converters.stringToUuid(_tmp_26);
            final UUID _tmpToAccountId;
            final String _tmp_27;
            if (_cursor.isNull(_cursorIndexOfToAccountId)) {
              _tmp_27 = null;
            } else {
              _tmp_27 = _cursor.getString(_cursorIndexOfToAccountId);
            }
            _tmpToAccountId = __converters.stringToUuid(_tmp_27);
            final String _tmpDescription;
            if (_cursor.isNull(_cursorIndexOfDescription)) {
              _tmpDescription = null;
            } else {
              _tmpDescription = _cursor.getString(_cursorIndexOfDescription);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _item = new LedgerEventEntity(_tmpId,_tmpType,_tmpAccountId,_tmpInstrumentId,_tmpPersonId,_tmpBusinessDate,_tmpRecordedAt,_tmpDedupKey,_tmpOccurrenceIndex,_tmpSource,_tmpQualityState,_tmpQualityReasons,_tmpImportId,_tmpReversalOf,_tmpReversalReason,_tmpQuantity,_tmpPricePerUnit,_tmpTotalCost,_tmpTotalProceeds,_tmpFees,_tmpAmount,_tmpQuantityHeld,_tmpCostPerUnit,_tmpAcquiredDate,_tmpRatioNumerator,_tmpRatioDenominator,_tmpFromAccountId,_tmpToAccountId,_tmpDescription,_tmpCurrency);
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
