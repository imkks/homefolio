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
import com.homefolio.model.AccountType;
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
public final class AccountDao_Impl implements AccountDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<AccountEntity> __insertionAdapterOfAccountEntity;

  private final Converters __converters = new Converters();

  private final EntityInsertionAdapter<AccountEntity> __insertionAdapterOfAccountEntity_1;

  private final EntityDeletionOrUpdateAdapter<AccountEntity> __updateAdapterOfAccountEntity;

  private final SharedSQLiteStatement __preparedStmtOfArchive;

  private final SharedSQLiteStatement __preparedStmtOfWipeAllAccounts;

  public AccountDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfAccountEntity = new EntityInsertionAdapter<AccountEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR ABORT INTO `accounts` (`id`,`person_id`,`type`,`label`,`institution`,`identifier_masked`,`created_at`,`updated_at`,`archived_at`) VALUES (?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final AccountEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.uuidToString(entity.getPersonId());
        if (_tmp_1 == null) {
          statement.bindNull(2);
        } else {
          statement.bindString(2, _tmp_1);
        }
        final String _tmp_2 = __converters.accountTypeToString(entity.getType());
        statement.bindString(3, _tmp_2);
        statement.bindString(4, entity.getLabel());
        if (entity.getInstitution() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getInstitution());
        }
        if (entity.getIdentifierMasked() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getIdentifierMasked());
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(7);
        } else {
          statement.bindLong(7, _tmp_3);
        }
        final Long _tmp_4 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_4 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_4);
        }
        final Long _tmp_5 = __converters.instantToEpochMilli(entity.getArchivedAt());
        if (_tmp_5 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_5);
        }
      }
    };
    this.__insertionAdapterOfAccountEntity_1 = new EntityInsertionAdapter<AccountEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR IGNORE INTO `accounts` (`id`,`person_id`,`type`,`label`,`institution`,`identifier_masked`,`created_at`,`updated_at`,`archived_at`) VALUES (?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final AccountEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.uuidToString(entity.getPersonId());
        if (_tmp_1 == null) {
          statement.bindNull(2);
        } else {
          statement.bindString(2, _tmp_1);
        }
        final String _tmp_2 = __converters.accountTypeToString(entity.getType());
        statement.bindString(3, _tmp_2);
        statement.bindString(4, entity.getLabel());
        if (entity.getInstitution() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getInstitution());
        }
        if (entity.getIdentifierMasked() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getIdentifierMasked());
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(7);
        } else {
          statement.bindLong(7, _tmp_3);
        }
        final Long _tmp_4 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_4 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_4);
        }
        final Long _tmp_5 = __converters.instantToEpochMilli(entity.getArchivedAt());
        if (_tmp_5 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_5);
        }
      }
    };
    this.__updateAdapterOfAccountEntity = new EntityDeletionOrUpdateAdapter<AccountEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "UPDATE OR ABORT `accounts` SET `id` = ?,`person_id` = ?,`type` = ?,`label` = ?,`institution` = ?,`identifier_masked` = ?,`created_at` = ?,`updated_at` = ?,`archived_at` = ? WHERE `id` = ?";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final AccountEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.uuidToString(entity.getPersonId());
        if (_tmp_1 == null) {
          statement.bindNull(2);
        } else {
          statement.bindString(2, _tmp_1);
        }
        final String _tmp_2 = __converters.accountTypeToString(entity.getType());
        statement.bindString(3, _tmp_2);
        statement.bindString(4, entity.getLabel());
        if (entity.getInstitution() == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, entity.getInstitution());
        }
        if (entity.getIdentifierMasked() == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, entity.getIdentifierMasked());
        }
        final Long _tmp_3 = __converters.instantToEpochMilli(entity.getCreatedAt());
        if (_tmp_3 == null) {
          statement.bindNull(7);
        } else {
          statement.bindLong(7, _tmp_3);
        }
        final Long _tmp_4 = __converters.instantToEpochMilli(entity.getUpdatedAt());
        if (_tmp_4 == null) {
          statement.bindNull(8);
        } else {
          statement.bindLong(8, _tmp_4);
        }
        final Long _tmp_5 = __converters.instantToEpochMilli(entity.getArchivedAt());
        if (_tmp_5 == null) {
          statement.bindNull(9);
        } else {
          statement.bindLong(9, _tmp_5);
        }
        final String _tmp_6 = __converters.uuidToString(entity.getId());
        if (_tmp_6 == null) {
          statement.bindNull(10);
        } else {
          statement.bindString(10, _tmp_6);
        }
      }
    };
    this.__preparedStmtOfArchive = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE accounts SET archived_at = ?, updated_at = ? WHERE id = ?";
        return _query;
      }
    };
    this.__preparedStmtOfWipeAllAccounts = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM accounts";
        return _query;
      }
    };
  }

  @Override
  public Object insert(final AccountEntity account, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfAccountEntity.insert(account);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object insertAllIgnore(final List<AccountEntity> accounts,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfAccountEntity_1.insert(accounts);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object update(final AccountEntity account, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __updateAdapterOfAccountEntity.handle(account);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object archive(final UUID id, final Instant at,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfArchive.acquire();
        int _argIndex = 1;
        final Long _tmp = __converters.instantToEpochMilli(at);
        if (_tmp == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindLong(_argIndex, _tmp);
        }
        _argIndex = 2;
        final Long _tmp_1 = __converters.instantToEpochMilli(at);
        if (_tmp_1 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindLong(_argIndex, _tmp_1);
        }
        _argIndex = 3;
        final String _tmp_2 = __converters.uuidToString(id);
        if (_tmp_2 == null) {
          _stmt.bindNull(_argIndex);
        } else {
          _stmt.bindString(_argIndex, _tmp_2);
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
          __preparedStmtOfArchive.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllAccounts(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllAccounts.acquire();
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
          __preparedStmtOfWipeAllAccounts.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<AccountEntity>> observeActive() {
    final String _sql = "SELECT * FROM accounts WHERE archived_at IS NULL ORDER BY label ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"accounts"}, new Callable<List<AccountEntity>>() {
      @Override
      @NonNull
      public List<AccountEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfType = CursorUtil.getColumnIndexOrThrow(_cursor, "type");
          final int _cursorIndexOfLabel = CursorUtil.getColumnIndexOrThrow(_cursor, "label");
          final int _cursorIndexOfInstitution = CursorUtil.getColumnIndexOrThrow(_cursor, "institution");
          final int _cursorIndexOfIdentifierMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "identifier_masked");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final int _cursorIndexOfArchivedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "archived_at");
          final List<AccountEntity> _result = new ArrayList<AccountEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final AccountEntity _item;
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
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            final UUID _tmp_3 = __converters.stringToUuid(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpPersonId = _tmp_3;
            }
            final AccountType _tmpType;
            final String _tmp_4;
            _tmp_4 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToAccountType(_tmp_4);
            final String _tmpLabel;
            _tmpLabel = _cursor.getString(_cursorIndexOfLabel);
            final String _tmpInstitution;
            if (_cursor.isNull(_cursorIndexOfInstitution)) {
              _tmpInstitution = null;
            } else {
              _tmpInstitution = _cursor.getString(_cursorIndexOfInstitution);
            }
            final String _tmpIdentifierMasked;
            if (_cursor.isNull(_cursorIndexOfIdentifierMasked)) {
              _tmpIdentifierMasked = null;
            } else {
              _tmpIdentifierMasked = _cursor.getString(_cursorIndexOfIdentifierMasked);
            }
            final Instant _tmpCreatedAt;
            final Long _tmp_5;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_6 = __converters.epochMilliToInstant(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_6;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_7;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_8 = __converters.epochMilliToInstant(_tmp_7);
            if (_tmp_8 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_8;
            }
            final Instant _tmpArchivedAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfArchivedAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfArchivedAt);
            }
            _tmpArchivedAt = __converters.epochMilliToInstant(_tmp_9);
            _item = new AccountEntity(_tmpId,_tmpPersonId,_tmpType,_tmpLabel,_tmpInstitution,_tmpIdentifierMasked,_tmpCreatedAt,_tmpUpdatedAt,_tmpArchivedAt);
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
  public Flow<List<AccountEntity>> observeActiveByPerson(final UUID personId) {
    final String _sql = "SELECT * FROM accounts WHERE person_id = ? AND archived_at IS NULL ORDER BY label ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(personId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"accounts"}, new Callable<List<AccountEntity>>() {
      @Override
      @NonNull
      public List<AccountEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfType = CursorUtil.getColumnIndexOrThrow(_cursor, "type");
          final int _cursorIndexOfLabel = CursorUtil.getColumnIndexOrThrow(_cursor, "label");
          final int _cursorIndexOfInstitution = CursorUtil.getColumnIndexOrThrow(_cursor, "institution");
          final int _cursorIndexOfIdentifierMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "identifier_masked");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final int _cursorIndexOfArchivedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "archived_at");
          final List<AccountEntity> _result = new ArrayList<AccountEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final AccountEntity _item;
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
            final UUID _tmpPersonId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPersonId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpPersonId = _tmp_4;
            }
            final AccountType _tmpType;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToAccountType(_tmp_5);
            final String _tmpLabel;
            _tmpLabel = _cursor.getString(_cursorIndexOfLabel);
            final String _tmpInstitution;
            if (_cursor.isNull(_cursorIndexOfInstitution)) {
              _tmpInstitution = null;
            } else {
              _tmpInstitution = _cursor.getString(_cursorIndexOfInstitution);
            }
            final String _tmpIdentifierMasked;
            if (_cursor.isNull(_cursorIndexOfIdentifierMasked)) {
              _tmpIdentifierMasked = null;
            } else {
              _tmpIdentifierMasked = _cursor.getString(_cursorIndexOfIdentifierMasked);
            }
            final Instant _tmpCreatedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_7;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_9 = __converters.epochMilliToInstant(_tmp_8);
            if (_tmp_9 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_9;
            }
            final Instant _tmpArchivedAt;
            final Long _tmp_10;
            if (_cursor.isNull(_cursorIndexOfArchivedAt)) {
              _tmp_10 = null;
            } else {
              _tmp_10 = _cursor.getLong(_cursorIndexOfArchivedAt);
            }
            _tmpArchivedAt = __converters.epochMilliToInstant(_tmp_10);
            _item = new AccountEntity(_tmpId,_tmpPersonId,_tmpType,_tmpLabel,_tmpInstitution,_tmpIdentifierMasked,_tmpCreatedAt,_tmpUpdatedAt,_tmpArchivedAt);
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
  public Object getById(final UUID id, final Continuation<? super AccountEntity> $completion) {
    final String _sql = "SELECT * FROM accounts WHERE id = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(id);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<AccountEntity>() {
      @Override
      @Nullable
      public AccountEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfType = CursorUtil.getColumnIndexOrThrow(_cursor, "type");
          final int _cursorIndexOfLabel = CursorUtil.getColumnIndexOrThrow(_cursor, "label");
          final int _cursorIndexOfInstitution = CursorUtil.getColumnIndexOrThrow(_cursor, "institution");
          final int _cursorIndexOfIdentifierMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "identifier_masked");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final int _cursorIndexOfArchivedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "archived_at");
          final AccountEntity _result;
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
            final UUID _tmpPersonId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfPersonId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpPersonId = _tmp_4;
            }
            final AccountType _tmpType;
            final String _tmp_5;
            _tmp_5 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToAccountType(_tmp_5);
            final String _tmpLabel;
            _tmpLabel = _cursor.getString(_cursorIndexOfLabel);
            final String _tmpInstitution;
            if (_cursor.isNull(_cursorIndexOfInstitution)) {
              _tmpInstitution = null;
            } else {
              _tmpInstitution = _cursor.getString(_cursorIndexOfInstitution);
            }
            final String _tmpIdentifierMasked;
            if (_cursor.isNull(_cursorIndexOfIdentifierMasked)) {
              _tmpIdentifierMasked = null;
            } else {
              _tmpIdentifierMasked = _cursor.getString(_cursorIndexOfIdentifierMasked);
            }
            final Instant _tmpCreatedAt;
            final Long _tmp_6;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_6 = null;
            } else {
              _tmp_6 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_7 = __converters.epochMilliToInstant(_tmp_6);
            if (_tmp_7 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_7;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_8;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_9 = __converters.epochMilliToInstant(_tmp_8);
            if (_tmp_9 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_9;
            }
            final Instant _tmpArchivedAt;
            final Long _tmp_10;
            if (_cursor.isNull(_cursorIndexOfArchivedAt)) {
              _tmp_10 = null;
            } else {
              _tmp_10 = _cursor.getLong(_cursorIndexOfArchivedAt);
            }
            _tmpArchivedAt = __converters.epochMilliToInstant(_tmp_10);
            _result = new AccountEntity(_tmpId,_tmpPersonId,_tmpType,_tmpLabel,_tmpInstitution,_tmpIdentifierMasked,_tmpCreatedAt,_tmpUpdatedAt,_tmpArchivedAt);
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
  public Object getAllSnapshot(final Continuation<? super List<AccountEntity>> $completion) {
    final String _sql = "SELECT * FROM accounts ORDER BY label ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<AccountEntity>>() {
      @Override
      @NonNull
      public List<AccountEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfId = CursorUtil.getColumnIndexOrThrow(_cursor, "id");
          final int _cursorIndexOfPersonId = CursorUtil.getColumnIndexOrThrow(_cursor, "person_id");
          final int _cursorIndexOfType = CursorUtil.getColumnIndexOrThrow(_cursor, "type");
          final int _cursorIndexOfLabel = CursorUtil.getColumnIndexOrThrow(_cursor, "label");
          final int _cursorIndexOfInstitution = CursorUtil.getColumnIndexOrThrow(_cursor, "institution");
          final int _cursorIndexOfIdentifierMasked = CursorUtil.getColumnIndexOrThrow(_cursor, "identifier_masked");
          final int _cursorIndexOfCreatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "created_at");
          final int _cursorIndexOfUpdatedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "updated_at");
          final int _cursorIndexOfArchivedAt = CursorUtil.getColumnIndexOrThrow(_cursor, "archived_at");
          final List<AccountEntity> _result = new ArrayList<AccountEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final AccountEntity _item;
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
            final UUID _tmpPersonId;
            final String _tmp_2;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_2 = null;
            } else {
              _tmp_2 = _cursor.getString(_cursorIndexOfPersonId);
            }
            final UUID _tmp_3 = __converters.stringToUuid(_tmp_2);
            if (_tmp_3 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpPersonId = _tmp_3;
            }
            final AccountType _tmpType;
            final String _tmp_4;
            _tmp_4 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToAccountType(_tmp_4);
            final String _tmpLabel;
            _tmpLabel = _cursor.getString(_cursorIndexOfLabel);
            final String _tmpInstitution;
            if (_cursor.isNull(_cursorIndexOfInstitution)) {
              _tmpInstitution = null;
            } else {
              _tmpInstitution = _cursor.getString(_cursorIndexOfInstitution);
            }
            final String _tmpIdentifierMasked;
            if (_cursor.isNull(_cursorIndexOfIdentifierMasked)) {
              _tmpIdentifierMasked = null;
            } else {
              _tmpIdentifierMasked = _cursor.getString(_cursorIndexOfIdentifierMasked);
            }
            final Instant _tmpCreatedAt;
            final Long _tmp_5;
            if (_cursor.isNull(_cursorIndexOfCreatedAt)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getLong(_cursorIndexOfCreatedAt);
            }
            final Instant _tmp_6 = __converters.epochMilliToInstant(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpCreatedAt = _tmp_6;
            }
            final Instant _tmpUpdatedAt;
            final Long _tmp_7;
            if (_cursor.isNull(_cursorIndexOfUpdatedAt)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getLong(_cursorIndexOfUpdatedAt);
            }
            final Instant _tmp_8 = __converters.epochMilliToInstant(_tmp_7);
            if (_tmp_8 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpUpdatedAt = _tmp_8;
            }
            final Instant _tmpArchivedAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfArchivedAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfArchivedAt);
            }
            _tmpArchivedAt = __converters.epochMilliToInstant(_tmp_9);
            _item = new AccountEntity(_tmpId,_tmpPersonId,_tmpType,_tmpLabel,_tmpInstitution,_tmpIdentifierMasked,_tmpCreatedAt,_tmpUpdatedAt,_tmpArchivedAt);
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
