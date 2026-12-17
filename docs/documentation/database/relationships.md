# Relationships

## Info

Normal Relationship handling is the use of [embedded documents](https://docs.mongodb.com/manual/tutorial/model-embedded-one-to-one-relationships-between-documents/).
However, sometimes there is a need for [relationsips beetween collections](https://docs.mongodb.com/manual/tutorial/model-referenced-one-to-many-relationships-between-documents/). There is a Relations Trait to be used in case classes for easy relationship handling.

## Relations trait

The Relations trait extends DAO case classes with relationship functions.

* relatedRecordForOneToOne (OneToOneRelationship and reference value needed)
* relatedRecordsForOneToMany (OneToManyRelationship and reference value needed)

## Demo
Simple Setup.

* User Collection(should have one login and multiple friends)
* Login Collection
* Friend Collection

```scala
import dev.mongocamp.driver.mongodb._

case class User(id: Long, name: String, loginId: String)
case class Login(id: String, email: String, password: String)
case class Friend(id: Long, name: String, userId: Long)

object UserDAO extends MongoDAO[User](provider, "user")
object LoginDAO extends MongoDAO[Login](provider, "login")
object FriendDAO extends MongoDAO[Friend](provider, "friend")
```

For relationship setup we create two Relationships in the UserDAO.

* OneToOne loginRelation  (LoginDAO, key is id in user collection)
* OneToMany friendsRelation (FriendDAO, key is userId in friend collection)

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/relation/RelationDemoDatabase.scala#user_dao


We extend the User case class with the Relations trait and add relation specific functions.

* login (create an Option of Login)
* friends (create a List of Friend)

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/relation/RelationDemoDatabase.scala#user_class

## Caching

Caching is opt-in: relationships with `useCache = true` cache related records in `RelationCache`. The default cache (`BoundedTtlRelationCache`) is backed by Caffeine, thread-safe and bounded by size and TTL (1000 entries, 5 minutes after write); cache entries are keyed by the database provider instance, database, collection, element type of the DAO and the relation key, so DAOs of different providers or with different element types on the same collection never share entries; use `removeFromCache` on a relationship or `RelationCache.removeCachedValue` to invalidate entries. The cache implementation can be exchanged by assigning
your own implementation of the `RelationCaching` trait (`addCachedValue`, `getCachedValue`, `hasCachedValue`, `removeCachedValue`).

```scala
import dev.mongocamp.driver.mongodb.relation.{ RelationCache, RelationCaching }

class MyRelationCache extends RelationCaching {
  // implement the four cache methods
}

RelationCache.relationCaching = new MyRelationCache
```
