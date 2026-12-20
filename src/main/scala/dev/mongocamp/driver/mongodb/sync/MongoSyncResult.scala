package dev.mongocamp.driver.mongodb.sync

import java.util.Date

/** Result of one sync run, stored in the sync log.
  *
  * `acknowleged` is the legacy spelling, kept because it is the stored field name of existing sync logs. Read the flag through [[acknowledged]].
  */
case class MongoSyncResult(
  collectionName: String,
  syncDate: Date = new Date(),
  acknowleged: Boolean = false,
  synced: Int = -1,
  countBefore: Int = -1,
  countAfter: Int = -1,
  syncTime: Long = -1,
  exception: Option[Exception] = None
) {

  /** `true` if the sync finished successfully. Reads `acknowleged`, the legacy spelling kept for stored sync logs. */
  def acknowledged: Boolean = acknowleged
}
