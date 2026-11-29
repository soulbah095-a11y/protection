package com.protection.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Historique des mouvements d'argent (stockage privé, sans doublons). */
class TxDb(ctx: Context) :
    SQLiteOpenHelper(ctx.createDeviceProtectedStorageContext(), "tx.db", null, 2) {

    data class Row(
        val ts: Long, val circuit: Int, val nature: String, val amount: Long, val fee: Long,
        val party: String?, val balance: Long?, val source: String, val certain: Boolean
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, circuit INTEGER, " +
                "nature TEXT, amount INTEGER, balance INTEGER, txid TEXT UNIQUE, source TEXT, " +
                "certain INTEGER, raw TEXT, fee INTEGER DEFAULT 0, party TEXT)"
        )
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) {
            db.execSQL("ALTER TABLE tx ADD COLUMN fee INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE tx ADD COLUMN party TEXT")
        }
    }

    private fun exists(db: SQLiteDatabase, sql: String, args: Array<String>): Boolean =
        db.rawQuery(sql, args).use { it.moveToFirst() }

    /** Retourne false si c'est un doublon (même identifiant, même message, ou même opération vue par une autre source). */
    fun insert(p: Parser.Parsed, ts: Long, source: String, raw: String, circuit: Int = 0): Boolean {
        val db = writableDatabase
        if (p.txId != null && exists(db, "SELECT 1 FROM tx WHERE txid=?", arrayOf(p.txId))) return false
        if (exists(db, "SELECT 1 FROM tx WHERE raw=? AND ts=?", arrayOf(raw, ts.toString()))) return false
        // SMS + notification Max it pour la même opération : on garde une seule ligne.
        if (exists(db, "SELECT 1 FROM tx WHERE amount=? AND nature=? AND ABS(ts-?)<180000 AND source<>?",
                arrayOf(p.amount.toString(), p.nature, ts.toString(), source))) return false
        val v = ContentValues().apply {
            put("ts", ts); put("circuit", circuit); put("nature", p.nature); put("amount", p.amount); put("fee", p.fee)
            if (p.party != null) put("party", p.party)
            if (p.balance != null) put("balance", p.balance)
            if (p.txId != null) put("txid", p.txId)
            put("source", source); put("certain", if (p.certain) 1 else 0); put("raw", raw)
        }
        return db.insertWithOnConflict("tx", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun recent(n: Int): List<Row> {
        val out = ArrayList<Row>()
        readableDatabase.rawQuery(
            "SELECT ts,circuit,nature,amount,balance,source,certain,fee,party FROM tx ORDER BY ts DESC LIMIT $n", null
        ).use {
            while (it.moveToNext()) out.add(
                Row(it.getLong(0), it.getInt(1), it.getString(2), it.getLong(3), it.getLong(7),
                    it.getString(8), if (it.isNull(4)) null else it.getLong(4), it.getString(5), it.getInt(6) == 1)
            )
        }
        return out
    }

    fun allAsc(): List<Row> {
        val out = ArrayList<Row>()
        readableDatabase.rawQuery(
            "SELECT ts,circuit,nature,amount,balance,source,certain,fee,party FROM tx ORDER BY ts ASC", null
        ).use {
            while (it.moveToNext()) out.add(
                Row(it.getLong(0), it.getInt(1), it.getString(2), it.getLong(3), it.getLong(7),
                    it.getString(8), if (it.isNull(4)) null else it.getLong(4), it.getString(5), it.getInt(6) == 1)
            )
        }
        return out
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM tx", null).use { it.moveToFirst(); it.getInt(0) }
    fun uncertain(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM tx WHERE certain=0", null).use { it.moveToFirst(); it.getInt(0) }

    /** Reclasse les anciennes opérations quand les numéros des amis sont (re)connus. */
    fun reclassify(accts: List<String>) {
        if (accts.isEmpty()) return
        val db = writableDatabase
        val rows = ArrayList<Triple<Long, String, String>>()
        db.rawQuery("SELECT id,nature,party FROM tx WHERE circuit<0 AND party IS NOT NULL", null).use {
            while (it.moveToNext()) rows.add(Triple(it.getLong(0), it.getString(1), it.getString(2)))
        }
        for ((id, nature, party) in rows) {
            if (!party.all { it.isDigit() }) continue
            val idx = accts.indexOfFirst { a -> a.filter { d -> d.isDigit() }.takeLast(9) == party.takeLast(9) }
            if (idx < 0) continue
            val newNature = when (nature) {
                "transfert" -> "envoi_ami"
                "entrant", "depot_recu" -> "retour_ami"
                else -> nature
            }
            db.execSQL("UPDATE tx SET circuit=?, nature=?, certain=1 WHERE id=?", arrayOf<Any>(idx, newNature, id))
        }
    }

    /** Par ami / circuit : (circuit, envoyé avec frais, retourné). */
    fun summary(): List<Triple<Int, Long, Long>> {
        val out = ArrayList<Triple<Int, Long, Long>>()
        readableDatabase.rawQuery(
            "SELECT circuit, SUM(CASE WHEN nature='envoi_ami' THEN amount+fee ELSE 0 END), " +
                "SUM(CASE WHEN nature='retour_ami' THEN amount ELSE 0 END) FROM tx WHERE circuit>=0 " +
                "GROUP BY circuit ORDER BY circuit", null
        ).use { while (it.moveToNext()) out.add(Triple(it.getInt(0), it.getLong(1), it.getLong(2))) }
        return out
    }

    /**
     * Contrôle par les soldes : si le solde d'une opération ne s'explique pas par la précédente,
     * une opération a probablement échappé au suivi (SMS non reçu). Signalé, jamais ignoré.
     */
    fun gaps(): List<String> {
        data class T(val ts: Long, val nature: String, val amount: Long, val fee: Long, val bal: Long)
        val list = ArrayList<T>()
        readableDatabase.rawQuery(
            "SELECT ts,nature,amount,fee,balance FROM tx WHERE balance IS NOT NULL ORDER BY ts ASC", null
        ).use { while (it.moveToNext()) list.add(T(it.getLong(0), it.getString(1), it.getLong(2), it.getLong(3), it.getLong(4))) }
        val fmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.FRANCE)
        val out = ArrayList<String>()
        for (i in 1 until list.size) {
            val a = list[i - 1]; val b = list[i]
            val expected = when (b.nature) {
                "transfert", "envoi_ami", "retrait", "paiement" -> listOf(a.bal - b.amount - b.fee)
                "retrait_bet", "depot_recu", "entrant", "retour_ami" -> listOf(a.bal + b.amount, a.bal + b.amount - b.fee)
                else -> continue
            }
            val diff = expected.minOf { Math.abs(b.bal - it) }
            if (diff > 2) out.add("⚠ ${fmt.format(java.util.Date(b.ts))} : écart de ${String.format(java.util.Locale.FRANCE, "%,d", b.bal - expected[0])} GNF, opération manquante ?")
        }
        return out
    }
}
