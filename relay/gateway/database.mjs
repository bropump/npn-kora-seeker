import {DatabaseSync} from 'node:sqlite';

export function openDatabase(filename) {
  const db=new DatabaseSync(filename);
  db.exec(`
    PRAGMA journal_mode=WAL;
    PRAGMA synchronous=FULL;
    PRAGMA busy_timeout=1000;
    CREATE TABLE IF NOT EXISTS devices(payer TEXT PRIMARY KEY, credential TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS challenges(payer TEXT PRIMARY KEY, challenge TEXT NOT NULL, until INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS recent(payer TEXT, nonce TEXT, ts INTEGER NOT NULL, heavy INTEGER NOT NULL, PRIMARY KEY(payer,nonce));
    CREATE INDEX IF NOT EXISTS recent_ts ON recent(ts);
    CREATE INDEX IF NOT EXISTS recent_payer_ts ON recent(payer,ts);
    CREATE TABLE IF NOT EXISTS daily_usage(payer TEXT,day TEXT,total INTEGER NOT NULL,heavy INTEGER NOT NULL,PRIMARY KEY(payer,day));
    CREATE TABLE IF NOT EXISTS hourly_usage(payer TEXT,hour TEXT,total INTEGER NOT NULL,PRIMARY KEY(payer,hour));
  `);
  return db;
}

export function acceptEnrollment(db,payer,challenge,key) {
  db.exec('BEGIN IMMEDIATE');
  try {
    const accepted=db.prepare('DELETE FROM challenges WHERE payer=? AND challenge=? AND until>=?').run(payer,challenge,Date.now()).changes;
    if(accepted) db.prepare('INSERT OR REPLACE INTO devices VALUES(?,?)').run(payer,JSON.stringify(key));
    db.exec('COMMIT');
    return Boolean(accepted);
  } catch(error) {
    db.exec('ROLLBACK');
    throw error;
  }
}
