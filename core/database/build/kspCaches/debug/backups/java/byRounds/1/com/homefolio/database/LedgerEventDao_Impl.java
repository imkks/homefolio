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
import java.lang.Boolean;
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
public final class LedgerEventDao_Impl implements LedgerEventDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<LedgerEventEntity> __insertionAdapterOfLedgerEventEntity;

  private final Converters __converters = new Converters();

  private final SharedSQLiteStatement __preparedStmtOfWipeAllEvents;

  public LedgerEventDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfLedgerEventEntity = new EntityInsertionAdapter<LedgerEventEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR IGNORE INTO `ledger_events` (`id`,`type`,`account_id`,`instrument_id`,`person_id`,`business_date`,`recorded_at`,`dedup_key`,`occurrence_index`,`source`,`quality_state`,`quality_reasons`,`import_id`,`reversal_of`,`reversal_reason`,`quantity`,`price_per_unit`,`total_cost`,`total_proceeds`,`fees`,`amount`,`quantity_held`,`cost_per_unit`,`acquired_date`,`ratio_numerator`,`ratio_denominator`,`from_account_id`,`to_account_id`,`description`,`currency`) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final LedgerEventEntity entity) {
        final String _tmp = __converters.uuidToString(entity.getId());
        if (_tmp == null) {
          statement.bindNull(1);
        } else {
          statement.bindString(1, _tmp);
        }
        final String _tmp_1 = __converters.ledgerEventTypeToString(entity.getType());
        statement.bindString(2, _tmp_1);
        final String _tmp_2 = __converters.uuidToString(entity.getAccountId());
        if (_tmp_2 == null) {
          statement.bindNull(3);
        } else {
          statement.bindString(3, _tmp_2);
        }
        final String _tmp_3 = __converters.uuidToString(entity.getInstrumentId());
        if (_tmp_3 == null) {
          statement.bindNull(4);
        } else {
          statement.bindString(4, _tmp_3);
        }
        final String _tmp_4 = __converters.uuidToString(entity.getPersonId());
        if (_tmp_4 == null) {
          statement.bindNull(5);
        } else {
          statement.bindString(5, _tmp_4);
        }
        final String _tmp_5 = __converters.localDateToString(entity.getBusinessDate());
        if (_tmp_5 == null) {
          statement.bindNull(6);
        } else {
          statement.bindString(6, _tmp_5);
        }
        final Long _tmp_6 = __converters.instantToEpochMilli(entity.getRecordedAt());
        if (_tmp_6 == null) {
          statement.bindNull(7);
        } else {
          statement.bindLong(7, _tmp_6);
        }
        if (entity.getDedupKey() == null) {
          statement.bindNull(8);
        } else {
          statement.bindString(8, entity.getDedupKey());
        }
        statement.bindLong(9, entity.getOccurrenceIndex());
        final String _tmp_7 = __converters.eventSourceToString(entity.getSource());
        statement.bindString(10, _tmp_7);
        final String _tmp_8 = __converters.qualityStateToString(entity.getQualityState());
        statement.bindString(11, _tmp_8);
        final String _tmp_9 = __converters.qualityReasonsToString(entity.getQualityReasons());
        statement.bindString(12, _tmp_9);
        final String _tmp_10 = __converters.uuidToString(entity.getImportId());
        if (_tmp_10 == null) {
          statement.bindNull(13);
        } else {
          statement.bindString(13, _tmp_10);
        }
        final String _tmp_11 = __converters.uuidToString(entity.getReversalOf());
        if (_tmp_11 == null) {
          statement.bindNull(14);
        } else {
          statement.bindString(14, _tmp_11);
        }
        if (entity.getReversalReason() == null) {
          statement.bindNull(15);
        } else {
          statement.bindString(15, entity.getReversalReason());
        }
        final String _tmp_12 = __converters.bigDecimalToString(entity.getQuantity());
        if (_tmp_12 == null) {
          statement.bindNull(16);
        } else {
          statement.bindString(16, _tmp_12);
        }
        final String _tmp_13 = __converters.bigDecimalToString(entity.getPricePerUnit());
        if (_tmp_13 == null) {
          statement.bindNull(17);
        } else {
          statement.bindString(17, _tmp_13);
        }
        final String _tmp_14 = __converters.bigDecimalToString(entity.getTotalCost());
        if (_tmp_14 == null) {
          statement.bindNull(18);
        } else {
          statement.bindString(18, _tmp_14);
        }
        final String _tmp_15 = __converters.bigDecimalToString(entity.getTotalProceeds());
        if (_tmp_15 == null) {
          statement.bindNull(19);
        } else {
          statement.bindString(19, _tmp_15);
        }
        final String _tmp_16 = __converters.bigDecimalToString(entity.getFees());
        if (_tmp_16 == null) {
          statement.bindNull(20);
        } else {
          statement.bindString(20, _tmp_16);
        }
        final String _tmp_17 = __converters.bigDecimalToString(entity.getAmount());
        if (_tmp_17 == null) {
          statement.bindNull(21);
        } else {
          statement.bindString(21, _tmp_17);
        }
        final String _tmp_18 = __converters.bigDecimalToString(entity.getQuantityHeld());
        if (_tmp_18 == null) {
          statement.bindNull(22);
        } else {
          statement.bindString(22, _tmp_18);
        }
        final String _tmp_19 = __converters.bigDecimalToString(entity.getCostPerUnit());
        if (_tmp_19 == null) {
          statement.bindNull(23);
        } else {
          statement.bindString(23, _tmp_19);
        }
        final String _tmp_20 = __converters.localDateToString(entity.getAcquiredDate());
        if (_tmp_20 == null) {
          statement.bindNull(24);
        } else {
          statement.bindString(24, _tmp_20);
        }
        if (entity.getRatioNumerator() == null) {
          statement.bindNull(25);
        } else {
          statement.bindLong(25, entity.getRatioNumerator());
        }
        if (entity.getRatioDenominator() == null) {
          statement.bindNull(26);
        } else {
          statement.bindLong(26, entity.getRatioDenominator());
        }
        final String _tmp_21 = __converters.uuidToString(entity.getFromAccountId());
        if (_tmp_21 == null) {
          statement.bindNull(27);
        } else {
          statement.bindString(27, _tmp_21);
        }
        final String _tmp_22 = __converters.uuidToString(entity.getToAccountId());
        if (_tmp_22 == null) {
          statement.bindNull(28);
        } else {
          statement.bindString(28, _tmp_22);
        }
        if (entity.getDescription() == null) {
          statement.bindNull(29);
        } else {
          statement.bindString(29, entity.getDescription());
        }
        statement.bindString(30, entity.getCurrency());
      }
    };
    this.__preparedStmtOfWipeAllEvents = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM ledger_events";
        return _query;
      }
    };
  }

  @Override
  public Object insert(final LedgerEventEntity event,
      final Continuation<? super Long> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Long>() {
      @Override
      @NonNull
      public Long call() throws Exception {
        __db.beginTransaction();
        try {
          final Long _result = __insertionAdapterOfLedgerEventEntity.insertAndReturnId(event);
          __db.setTransactionSuccessful();
          return _result;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object insertAll(final List<LedgerEventEntity> events,
      final Continuation<? super List<Long>> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<List<Long>>() {
      @Override
      @NonNull
      public List<Long> call() throws Exception {
        __db.beginTransaction();
        try {
          final List<Long> _result = __insertionAdapterOfLedgerEventEntity.insertAndReturnIdsList(events);
          __db.setTransactionSuccessful();
          return _result;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object wipeAllEvents(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfWipeAllEvents.acquire();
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
          __preparedStmtOfWipeAllEvents.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<LedgerEventEntity>> observeAll() {
    final String _sql = "SELECT * FROM ledger_events ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"ledger_events"}, new Callable<List<LedgerEventEntity>>() {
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
            final LedgerEventType _tmpType;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToLedgerEventType(_tmp_2);
            final UUID _tmpAccountId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfAccountId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfAccountId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpAccountId = _tmp_4;
            }
            final UUID _tmpInstrumentId;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_6 = __converters.stringToUuid(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_6;
            }
            final UUID _tmpPersonId;
            final String _tmp_7;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_7);
            final LocalDate _tmpBusinessDate;
            final String _tmp_8;
            if (_cursor.isNull(_cursorIndexOfBusinessDate)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getString(_cursorIndexOfBusinessDate);
            }
            _tmpBusinessDate = __converters.stringToLocalDate(_tmp_8);
            final Instant _tmpRecordedAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfRecordedAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfRecordedAt);
            }
            final Instant _tmp_10 = __converters.epochMilliToInstant(_tmp_9);
            if (_tmp_10 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpRecordedAt = _tmp_10;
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
            final String _tmp_11;
            _tmp_11 = _cursor.getString(_cursorIndexOfSource);
            _tmpSource = __converters.stringToEventSource(_tmp_11);
            final QualityState _tmpQualityState;
            final String _tmp_12;
            _tmp_12 = _cursor.getString(_cursorIndexOfQualityState);
            _tmpQualityState = __converters.stringToQualityState(_tmp_12);
            final Set<QualityReason> _tmpQualityReasons;
            final String _tmp_13;
            _tmp_13 = _cursor.getString(_cursorIndexOfQualityReasons);
            _tmpQualityReasons = __converters.stringToQualityReasons(_tmp_13);
            final UUID _tmpImportId;
            final String _tmp_14;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_14 = null;
            } else {
              _tmp_14 = _cursor.getString(_cursorIndexOfImportId);
            }
            _tmpImportId = __converters.stringToUuid(_tmp_14);
            final UUID _tmpReversalOf;
            final String _tmp_15;
            if (_cursor.isNull(_cursorIndexOfReversalOf)) {
              _tmp_15 = null;
            } else {
              _tmp_15 = _cursor.getString(_cursorIndexOfReversalOf);
            }
            _tmpReversalOf = __converters.stringToUuid(_tmp_15);
            final String _tmpReversalReason;
            if (_cursor.isNull(_cursorIndexOfReversalReason)) {
              _tmpReversalReason = null;
            } else {
              _tmpReversalReason = _cursor.getString(_cursorIndexOfReversalReason);
            }
            final BigDecimal _tmpQuantity;
            final String _tmp_16;
            if (_cursor.isNull(_cursorIndexOfQuantity)) {
              _tmp_16 = null;
            } else {
              _tmp_16 = _cursor.getString(_cursorIndexOfQuantity);
            }
            _tmpQuantity = __converters.stringToBigDecimal(_tmp_16);
            final BigDecimal _tmpPricePerUnit;
            final String _tmp_17;
            if (_cursor.isNull(_cursorIndexOfPricePerUnit)) {
              _tmp_17 = null;
            } else {
              _tmp_17 = _cursor.getString(_cursorIndexOfPricePerUnit);
            }
            _tmpPricePerUnit = __converters.stringToBigDecimal(_tmp_17);
            final BigDecimal _tmpTotalCost;
            final String _tmp_18;
            if (_cursor.isNull(_cursorIndexOfTotalCost)) {
              _tmp_18 = null;
            } else {
              _tmp_18 = _cursor.getString(_cursorIndexOfTotalCost);
            }
            _tmpTotalCost = __converters.stringToBigDecimal(_tmp_18);
            final BigDecimal _tmpTotalProceeds;
            final String _tmp_19;
            if (_cursor.isNull(_cursorIndexOfTotalProceeds)) {
              _tmp_19 = null;
            } else {
              _tmp_19 = _cursor.getString(_cursorIndexOfTotalProceeds);
            }
            _tmpTotalProceeds = __converters.stringToBigDecimal(_tmp_19);
            final BigDecimal _tmpFees;
            final String _tmp_20;
            if (_cursor.isNull(_cursorIndexOfFees)) {
              _tmp_20 = null;
            } else {
              _tmp_20 = _cursor.getString(_cursorIndexOfFees);
            }
            _tmpFees = __converters.stringToBigDecimal(_tmp_20);
            final BigDecimal _tmpAmount;
            final String _tmp_21;
            if (_cursor.isNull(_cursorIndexOfAmount)) {
              _tmp_21 = null;
            } else {
              _tmp_21 = _cursor.getString(_cursorIndexOfAmount);
            }
            _tmpAmount = __converters.stringToBigDecimal(_tmp_21);
            final BigDecimal _tmpQuantityHeld;
            final String _tmp_22;
            if (_cursor.isNull(_cursorIndexOfQuantityHeld)) {
              _tmp_22 = null;
            } else {
              _tmp_22 = _cursor.getString(_cursorIndexOfQuantityHeld);
            }
            _tmpQuantityHeld = __converters.stringToBigDecimal(_tmp_22);
            final BigDecimal _tmpCostPerUnit;
            final String _tmp_23;
            if (_cursor.isNull(_cursorIndexOfCostPerUnit)) {
              _tmp_23 = null;
            } else {
              _tmp_23 = _cursor.getString(_cursorIndexOfCostPerUnit);
            }
            _tmpCostPerUnit = __converters.stringToBigDecimal(_tmp_23);
            final LocalDate _tmpAcquiredDate;
            final String _tmp_24;
            if (_cursor.isNull(_cursorIndexOfAcquiredDate)) {
              _tmp_24 = null;
            } else {
              _tmp_24 = _cursor.getString(_cursorIndexOfAcquiredDate);
            }
            _tmpAcquiredDate = __converters.stringToLocalDate(_tmp_24);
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
            final String _tmp_25;
            if (_cursor.isNull(_cursorIndexOfFromAccountId)) {
              _tmp_25 = null;
            } else {
              _tmp_25 = _cursor.getString(_cursorIndexOfFromAccountId);
            }
            _tmpFromAccountId = __converters.stringToUuid(_tmp_25);
            final UUID _tmpToAccountId;
            final String _tmp_26;
            if (_cursor.isNull(_cursorIndexOfToAccountId)) {
              _tmp_26 = null;
            } else {
              _tmp_26 = _cursor.getString(_cursorIndexOfToAccountId);
            }
            _tmpToAccountId = __converters.stringToUuid(_tmp_26);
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
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Object getAll(final Continuation<? super List<LedgerEventEntity>> $completion) {
    final String _sql = "SELECT * FROM ledger_events ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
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
            final LedgerEventType _tmpType;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToLedgerEventType(_tmp_2);
            final UUID _tmpAccountId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfAccountId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfAccountId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpAccountId = _tmp_4;
            }
            final UUID _tmpInstrumentId;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_6 = __converters.stringToUuid(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_6;
            }
            final UUID _tmpPersonId;
            final String _tmp_7;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_7);
            final LocalDate _tmpBusinessDate;
            final String _tmp_8;
            if (_cursor.isNull(_cursorIndexOfBusinessDate)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getString(_cursorIndexOfBusinessDate);
            }
            _tmpBusinessDate = __converters.stringToLocalDate(_tmp_8);
            final Instant _tmpRecordedAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfRecordedAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfRecordedAt);
            }
            final Instant _tmp_10 = __converters.epochMilliToInstant(_tmp_9);
            if (_tmp_10 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpRecordedAt = _tmp_10;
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
            final String _tmp_11;
            _tmp_11 = _cursor.getString(_cursorIndexOfSource);
            _tmpSource = __converters.stringToEventSource(_tmp_11);
            final QualityState _tmpQualityState;
            final String _tmp_12;
            _tmp_12 = _cursor.getString(_cursorIndexOfQualityState);
            _tmpQualityState = __converters.stringToQualityState(_tmp_12);
            final Set<QualityReason> _tmpQualityReasons;
            final String _tmp_13;
            _tmp_13 = _cursor.getString(_cursorIndexOfQualityReasons);
            _tmpQualityReasons = __converters.stringToQualityReasons(_tmp_13);
            final UUID _tmpImportId;
            final String _tmp_14;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_14 = null;
            } else {
              _tmp_14 = _cursor.getString(_cursorIndexOfImportId);
            }
            _tmpImportId = __converters.stringToUuid(_tmp_14);
            final UUID _tmpReversalOf;
            final String _tmp_15;
            if (_cursor.isNull(_cursorIndexOfReversalOf)) {
              _tmp_15 = null;
            } else {
              _tmp_15 = _cursor.getString(_cursorIndexOfReversalOf);
            }
            _tmpReversalOf = __converters.stringToUuid(_tmp_15);
            final String _tmpReversalReason;
            if (_cursor.isNull(_cursorIndexOfReversalReason)) {
              _tmpReversalReason = null;
            } else {
              _tmpReversalReason = _cursor.getString(_cursorIndexOfReversalReason);
            }
            final BigDecimal _tmpQuantity;
            final String _tmp_16;
            if (_cursor.isNull(_cursorIndexOfQuantity)) {
              _tmp_16 = null;
            } else {
              _tmp_16 = _cursor.getString(_cursorIndexOfQuantity);
            }
            _tmpQuantity = __converters.stringToBigDecimal(_tmp_16);
            final BigDecimal _tmpPricePerUnit;
            final String _tmp_17;
            if (_cursor.isNull(_cursorIndexOfPricePerUnit)) {
              _tmp_17 = null;
            } else {
              _tmp_17 = _cursor.getString(_cursorIndexOfPricePerUnit);
            }
            _tmpPricePerUnit = __converters.stringToBigDecimal(_tmp_17);
            final BigDecimal _tmpTotalCost;
            final String _tmp_18;
            if (_cursor.isNull(_cursorIndexOfTotalCost)) {
              _tmp_18 = null;
            } else {
              _tmp_18 = _cursor.getString(_cursorIndexOfTotalCost);
            }
            _tmpTotalCost = __converters.stringToBigDecimal(_tmp_18);
            final BigDecimal _tmpTotalProceeds;
            final String _tmp_19;
            if (_cursor.isNull(_cursorIndexOfTotalProceeds)) {
              _tmp_19 = null;
            } else {
              _tmp_19 = _cursor.getString(_cursorIndexOfTotalProceeds);
            }
            _tmpTotalProceeds = __converters.stringToBigDecimal(_tmp_19);
            final BigDecimal _tmpFees;
            final String _tmp_20;
            if (_cursor.isNull(_cursorIndexOfFees)) {
              _tmp_20 = null;
            } else {
              _tmp_20 = _cursor.getString(_cursorIndexOfFees);
            }
            _tmpFees = __converters.stringToBigDecimal(_tmp_20);
            final BigDecimal _tmpAmount;
            final String _tmp_21;
            if (_cursor.isNull(_cursorIndexOfAmount)) {
              _tmp_21 = null;
            } else {
              _tmp_21 = _cursor.getString(_cursorIndexOfAmount);
            }
            _tmpAmount = __converters.stringToBigDecimal(_tmp_21);
            final BigDecimal _tmpQuantityHeld;
            final String _tmp_22;
            if (_cursor.isNull(_cursorIndexOfQuantityHeld)) {
              _tmp_22 = null;
            } else {
              _tmp_22 = _cursor.getString(_cursorIndexOfQuantityHeld);
            }
            _tmpQuantityHeld = __converters.stringToBigDecimal(_tmp_22);
            final BigDecimal _tmpCostPerUnit;
            final String _tmp_23;
            if (_cursor.isNull(_cursorIndexOfCostPerUnit)) {
              _tmp_23 = null;
            } else {
              _tmp_23 = _cursor.getString(_cursorIndexOfCostPerUnit);
            }
            _tmpCostPerUnit = __converters.stringToBigDecimal(_tmp_23);
            final LocalDate _tmpAcquiredDate;
            final String _tmp_24;
            if (_cursor.isNull(_cursorIndexOfAcquiredDate)) {
              _tmp_24 = null;
            } else {
              _tmp_24 = _cursor.getString(_cursorIndexOfAcquiredDate);
            }
            _tmpAcquiredDate = __converters.stringToLocalDate(_tmp_24);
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
            final String _tmp_25;
            if (_cursor.isNull(_cursorIndexOfFromAccountId)) {
              _tmp_25 = null;
            } else {
              _tmp_25 = _cursor.getString(_cursorIndexOfFromAccountId);
            }
            _tmpFromAccountId = __converters.stringToUuid(_tmp_25);
            final UUID _tmpToAccountId;
            final String _tmp_26;
            if (_cursor.isNull(_cursorIndexOfToAccountId)) {
              _tmp_26 = null;
            } else {
              _tmp_26 = _cursor.getString(_cursorIndexOfToAccountId);
            }
            _tmpToAccountId = __converters.stringToUuid(_tmp_26);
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

  @Override
  public Flow<List<LedgerEventEntity>> observeByPerson(final UUID personId) {
    final String _sql = "SELECT * FROM ledger_events WHERE person_id = ? ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(personId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"ledger_events"}, new Callable<List<LedgerEventEntity>>() {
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
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Flow<List<LedgerEventEntity>> observeByAccount(final UUID accountId) {
    final String _sql = "SELECT * FROM ledger_events WHERE account_id = ? ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(accountId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"ledger_events"}, new Callable<List<LedgerEventEntity>>() {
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
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Flow<List<LedgerEventEntity>> observeByInstrument(final UUID instrumentId) {
    final String _sql = "SELECT * FROM ledger_events WHERE instrument_id = ? ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(instrumentId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    return CoroutinesRoom.createFlow(__db, false, new String[] {"ledger_events"}, new Callable<List<LedgerEventEntity>>() {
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
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Object getById(final UUID id, final Continuation<? super LedgerEventEntity> $completion) {
    final String _sql = "SELECT * FROM ledger_events WHERE id = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(id);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<LedgerEventEntity>() {
      @Override
      @Nullable
      public LedgerEventEntity call() throws Exception {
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
          final LedgerEventEntity _result;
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
            _result = new LedgerEventEntity(_tmpId,_tmpType,_tmpAccountId,_tmpInstrumentId,_tmpPersonId,_tmpBusinessDate,_tmpRecordedAt,_tmpDedupKey,_tmpOccurrenceIndex,_tmpSource,_tmpQualityState,_tmpQualityReasons,_tmpImportId,_tmpReversalOf,_tmpReversalReason,_tmpQuantity,_tmpPricePerUnit,_tmpTotalCost,_tmpTotalProceeds,_tmpFees,_tmpAmount,_tmpQuantityHeld,_tmpCostPerUnit,_tmpAcquiredDate,_tmpRatioNumerator,_tmpRatioDenominator,_tmpFromAccountId,_tmpToAccountId,_tmpDescription,_tmpCurrency);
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
  public Flow<Integer> observeCount() {
    final String _sql = "SELECT COUNT(*) FROM ledger_events";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"ledger_events"}, new Callable<Integer>() {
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
    final String _sql = "SELECT COUNT(*) FROM ledger_events";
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
  public Object findByDedupIdentity(final String dedupKey, final int occurrenceIndex,
      final Continuation<? super LedgerEventEntity> $completion) {
    final String _sql = "SELECT * FROM ledger_events WHERE dedup_key = ? AND occurrence_index = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, dedupKey);
    _argIndex = 2;
    _statement.bindLong(_argIndex, occurrenceIndex);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<LedgerEventEntity>() {
      @Override
      @Nullable
      public LedgerEventEntity call() throws Exception {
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
          final LedgerEventEntity _result;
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
            final LedgerEventType _tmpType;
            final String _tmp_2;
            _tmp_2 = _cursor.getString(_cursorIndexOfType);
            _tmpType = __converters.stringToLedgerEventType(_tmp_2);
            final UUID _tmpAccountId;
            final String _tmp_3;
            if (_cursor.isNull(_cursorIndexOfAccountId)) {
              _tmp_3 = null;
            } else {
              _tmp_3 = _cursor.getString(_cursorIndexOfAccountId);
            }
            final UUID _tmp_4 = __converters.stringToUuid(_tmp_3);
            if (_tmp_4 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpAccountId = _tmp_4;
            }
            final UUID _tmpInstrumentId;
            final String _tmp_5;
            if (_cursor.isNull(_cursorIndexOfInstrumentId)) {
              _tmp_5 = null;
            } else {
              _tmp_5 = _cursor.getString(_cursorIndexOfInstrumentId);
            }
            final UUID _tmp_6 = __converters.stringToUuid(_tmp_5);
            if (_tmp_6 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _tmpInstrumentId = _tmp_6;
            }
            final UUID _tmpPersonId;
            final String _tmp_7;
            if (_cursor.isNull(_cursorIndexOfPersonId)) {
              _tmp_7 = null;
            } else {
              _tmp_7 = _cursor.getString(_cursorIndexOfPersonId);
            }
            _tmpPersonId = __converters.stringToUuid(_tmp_7);
            final LocalDate _tmpBusinessDate;
            final String _tmp_8;
            if (_cursor.isNull(_cursorIndexOfBusinessDate)) {
              _tmp_8 = null;
            } else {
              _tmp_8 = _cursor.getString(_cursorIndexOfBusinessDate);
            }
            _tmpBusinessDate = __converters.stringToLocalDate(_tmp_8);
            final Instant _tmpRecordedAt;
            final Long _tmp_9;
            if (_cursor.isNull(_cursorIndexOfRecordedAt)) {
              _tmp_9 = null;
            } else {
              _tmp_9 = _cursor.getLong(_cursorIndexOfRecordedAt);
            }
            final Instant _tmp_10 = __converters.epochMilliToInstant(_tmp_9);
            if (_tmp_10 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.time.Instant', but it was NULL.");
            } else {
              _tmpRecordedAt = _tmp_10;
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
            final String _tmp_11;
            _tmp_11 = _cursor.getString(_cursorIndexOfSource);
            _tmpSource = __converters.stringToEventSource(_tmp_11);
            final QualityState _tmpQualityState;
            final String _tmp_12;
            _tmp_12 = _cursor.getString(_cursorIndexOfQualityState);
            _tmpQualityState = __converters.stringToQualityState(_tmp_12);
            final Set<QualityReason> _tmpQualityReasons;
            final String _tmp_13;
            _tmp_13 = _cursor.getString(_cursorIndexOfQualityReasons);
            _tmpQualityReasons = __converters.stringToQualityReasons(_tmp_13);
            final UUID _tmpImportId;
            final String _tmp_14;
            if (_cursor.isNull(_cursorIndexOfImportId)) {
              _tmp_14 = null;
            } else {
              _tmp_14 = _cursor.getString(_cursorIndexOfImportId);
            }
            _tmpImportId = __converters.stringToUuid(_tmp_14);
            final UUID _tmpReversalOf;
            final String _tmp_15;
            if (_cursor.isNull(_cursorIndexOfReversalOf)) {
              _tmp_15 = null;
            } else {
              _tmp_15 = _cursor.getString(_cursorIndexOfReversalOf);
            }
            _tmpReversalOf = __converters.stringToUuid(_tmp_15);
            final String _tmpReversalReason;
            if (_cursor.isNull(_cursorIndexOfReversalReason)) {
              _tmpReversalReason = null;
            } else {
              _tmpReversalReason = _cursor.getString(_cursorIndexOfReversalReason);
            }
            final BigDecimal _tmpQuantity;
            final String _tmp_16;
            if (_cursor.isNull(_cursorIndexOfQuantity)) {
              _tmp_16 = null;
            } else {
              _tmp_16 = _cursor.getString(_cursorIndexOfQuantity);
            }
            _tmpQuantity = __converters.stringToBigDecimal(_tmp_16);
            final BigDecimal _tmpPricePerUnit;
            final String _tmp_17;
            if (_cursor.isNull(_cursorIndexOfPricePerUnit)) {
              _tmp_17 = null;
            } else {
              _tmp_17 = _cursor.getString(_cursorIndexOfPricePerUnit);
            }
            _tmpPricePerUnit = __converters.stringToBigDecimal(_tmp_17);
            final BigDecimal _tmpTotalCost;
            final String _tmp_18;
            if (_cursor.isNull(_cursorIndexOfTotalCost)) {
              _tmp_18 = null;
            } else {
              _tmp_18 = _cursor.getString(_cursorIndexOfTotalCost);
            }
            _tmpTotalCost = __converters.stringToBigDecimal(_tmp_18);
            final BigDecimal _tmpTotalProceeds;
            final String _tmp_19;
            if (_cursor.isNull(_cursorIndexOfTotalProceeds)) {
              _tmp_19 = null;
            } else {
              _tmp_19 = _cursor.getString(_cursorIndexOfTotalProceeds);
            }
            _tmpTotalProceeds = __converters.stringToBigDecimal(_tmp_19);
            final BigDecimal _tmpFees;
            final String _tmp_20;
            if (_cursor.isNull(_cursorIndexOfFees)) {
              _tmp_20 = null;
            } else {
              _tmp_20 = _cursor.getString(_cursorIndexOfFees);
            }
            _tmpFees = __converters.stringToBigDecimal(_tmp_20);
            final BigDecimal _tmpAmount;
            final String _tmp_21;
            if (_cursor.isNull(_cursorIndexOfAmount)) {
              _tmp_21 = null;
            } else {
              _tmp_21 = _cursor.getString(_cursorIndexOfAmount);
            }
            _tmpAmount = __converters.stringToBigDecimal(_tmp_21);
            final BigDecimal _tmpQuantityHeld;
            final String _tmp_22;
            if (_cursor.isNull(_cursorIndexOfQuantityHeld)) {
              _tmp_22 = null;
            } else {
              _tmp_22 = _cursor.getString(_cursorIndexOfQuantityHeld);
            }
            _tmpQuantityHeld = __converters.stringToBigDecimal(_tmp_22);
            final BigDecimal _tmpCostPerUnit;
            final String _tmp_23;
            if (_cursor.isNull(_cursorIndexOfCostPerUnit)) {
              _tmp_23 = null;
            } else {
              _tmp_23 = _cursor.getString(_cursorIndexOfCostPerUnit);
            }
            _tmpCostPerUnit = __converters.stringToBigDecimal(_tmp_23);
            final LocalDate _tmpAcquiredDate;
            final String _tmp_24;
            if (_cursor.isNull(_cursorIndexOfAcquiredDate)) {
              _tmp_24 = null;
            } else {
              _tmp_24 = _cursor.getString(_cursorIndexOfAcquiredDate);
            }
            _tmpAcquiredDate = __converters.stringToLocalDate(_tmp_24);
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
            final String _tmp_25;
            if (_cursor.isNull(_cursorIndexOfFromAccountId)) {
              _tmp_25 = null;
            } else {
              _tmp_25 = _cursor.getString(_cursorIndexOfFromAccountId);
            }
            _tmpFromAccountId = __converters.stringToUuid(_tmp_25);
            final UUID _tmpToAccountId;
            final String _tmp_26;
            if (_cursor.isNull(_cursorIndexOfToAccountId)) {
              _tmp_26 = null;
            } else {
              _tmp_26 = _cursor.getString(_cursorIndexOfToAccountId);
            }
            _tmpToAccountId = __converters.stringToUuid(_tmp_26);
            final String _tmpDescription;
            if (_cursor.isNull(_cursorIndexOfDescription)) {
              _tmpDescription = null;
            } else {
              _tmpDescription = _cursor.getString(_cursorIndexOfDescription);
            }
            final String _tmpCurrency;
            _tmpCurrency = _cursor.getString(_cursorIndexOfCurrency);
            _result = new LedgerEventEntity(_tmpId,_tmpType,_tmpAccountId,_tmpInstrumentId,_tmpPersonId,_tmpBusinessDate,_tmpRecordedAt,_tmpDedupKey,_tmpOccurrenceIndex,_tmpSource,_tmpQualityState,_tmpQualityReasons,_tmpImportId,_tmpReversalOf,_tmpReversalReason,_tmpQuantity,_tmpPricePerUnit,_tmpTotalCost,_tmpTotalProceeds,_tmpFees,_tmpAmount,_tmpQuantityHeld,_tmpCostPerUnit,_tmpAcquiredDate,_tmpRatioNumerator,_tmpRatioDenominator,_tmpFromAccountId,_tmpToAccountId,_tmpDescription,_tmpCurrency);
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
  public Object reversedEventIds(final Continuation<? super List<UUID>> $completion) {
    final String _sql = "SELECT reversal_of FROM ledger_events WHERE reversal_of IS NOT NULL";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<UUID>>() {
      @Override
      @NonNull
      public List<UUID> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final List<UUID> _result = new ArrayList<UUID>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final UUID _item;
            final String _tmp;
            if (_cursor.isNull(0)) {
              _tmp = null;
            } else {
              _tmp = _cursor.getString(0);
            }
            final UUID _tmp_1 = __converters.stringToUuid(_tmp);
            if (_tmp_1 == null) {
              throw new IllegalStateException("Expected NON-NULL 'java.util.UUID', but it was NULL.");
            } else {
              _item = _tmp_1;
            }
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
  public Object isReversed(final UUID eventId, final Continuation<? super Boolean> $completion) {
    final String _sql = "SELECT EXISTS(SELECT 1 FROM ledger_events WHERE reversal_of = ?)";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.uuidToString(eventId);
    if (_tmp == null) {
      _statement.bindNull(_argIndex);
    } else {
      _statement.bindString(_argIndex, _tmp);
    }
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<Boolean>() {
      @Override
      @NonNull
      public Boolean call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final Boolean _result;
          if (_cursor.moveToFirst()) {
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(0);
            _result = _tmp_1 != 0;
          } else {
            _result = false;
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
  public Object getAsOf(final LocalDate asOf,
      final Continuation<? super List<LedgerEventEntity>> $completion) {
    final String _sql = "SELECT * FROM ledger_events WHERE business_date IS NULL OR business_date <= ? ORDER BY recorded_at ASC, id ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    final String _tmp = __converters.localDateToString(asOf);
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
