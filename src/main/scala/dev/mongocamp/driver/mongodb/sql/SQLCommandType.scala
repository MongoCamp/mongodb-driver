package dev.mongocamp.driver.mongodb.sql

object SQLCommandType extends Enumeration {

  type SQLCommandType = Value

  val Delete, Select, Update, Insert, CreateIndex, DropTable, DropIndex, DropDatabase, ShowDatabases, ShowTables, Execute, AlterTable, CreateTable = Value

}
