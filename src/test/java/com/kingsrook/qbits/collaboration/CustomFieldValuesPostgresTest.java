/*
 * Copyright (c) 2021-2025 Kingsrook, LLC
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * QQQ - Low-code Application Framework for Engineers.
 * Copyright (C) 2021-2025.  Kingsrook, LLC
 * 651 N Broad St Ste 205 # 6917 | Middletown DE 19709 | United States
 * contact@kingsrook.com
 * https://github.com/Kingsrook/
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.kingsrook.qbits.collaboration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.kingsrook.qbits.collaboration.customfields.CustomFieldValueProvider;
import com.kingsrook.qbits.collaboration.customfields.FieldCriteriaExpander;
import com.kingsrook.qbits.collaboration.model.CollaborationTables;
import com.kingsrook.qbits.collaboration.permissions.CollaborationPermissions;
import com.kingsrook.qbits.collaboration.tags.TagCriteriaExpander;
import com.kingsrook.qbits.collaboration.tags.TagValueProvider;
import com.kingsrook.qbits.collaboration.tags.TagsService;
import com.kingsrook.qqq.backend.core.actions.tables.QueryAction;
import com.kingsrook.qqq.backend.core.actions.tables.RecordSearchAction;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.exceptions.QPermissionDeniedException;
import com.kingsrook.qqq.backend.core.model.actions.tables.QInputSource;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QCriteriaOperator;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QueryInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.search.RecordSearchInput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.code.QCodeReference;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QFieldMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QFieldType;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QVirtualFieldMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.permissions.PermissionLevel;
import com.kingsrook.qqq.backend.core.model.metadata.permissions.QPermissionRules;
import com.kingsrook.qqq.backend.core.model.metadata.tables.QTableMetaData;
import com.kingsrook.qqq.backend.module.postgres.model.metadata.PostgreSQLBackendMetaData;
import com.kingsrook.qqq.backend.module.rdbms.actions.RDBMSTransaction;
import com.kingsrook.qqq.backend.module.rdbms.jdbc.ConnectionManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*******************************************************************************
 ** Verify provider reads using a real database and explicit caller transactions.
 *******************************************************************************/
class CustomFieldValuesPostgresTest extends PersonalServiceFixture
{
   private static GenericContainer<?> postgres;

   /*******************************************************************************
    ** Own an isolated database; never connect to an application database.
    *******************************************************************************/
   @BeforeAll
   static void startPostgres()
   {
      postgres = new GenericContainer<>("postgres:17-alpine").withEnv("POSTGRES_PASSWORD", "eav-fixture-only")
         .withExposedPorts(5432).waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));
      postgres.start();
   }

   /*******************************************************************************
    ** Stop only the fixture's database.
    *******************************************************************************/
   @AfterAll
   static void stopPostgres()
   {
      if(postgres != null)
      {
         postgres.stop();
      }
   }

   /*******************************************************************************
    ** Reuse the secured host metadata with real PostgreSQL storage.
    *******************************************************************************/
   @Override
   @BeforeEach
   public void setUp() throws Exception
   {
      super.setUp();
      instance.getBackends().remove("memory");
      instance.addBackend(new PostgreSQLBackendMetaData().withName("memory").withHostName(postgres.getHost())
         .withPort(postgres.getMappedPort(5432)).withDatabaseName("postgres").withUsername("postgres").withPassword("eav-fixture-only"));
      try(Connection connection = connect(); var sql = connection.createStatement())
      {
         sql.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
         sql.execute(CollaborationSchema.postgresScript(config));
         sql.execute("CREATE TABLE document (id INTEGER PRIMARY KEY, title TEXT, tenant TEXT)");
         sql.execute("INSERT INTO document VALUES (1, 'Visible', 'a'), (3, 'Private', 'b')");
      }
      CollaborationRecords.insert(CollaborationTables.FIELD_DEFINITION, new QRecord().withValue("tableName", "document")
         .withValue("name", "rating").withValue("label", "Rating").withValue("type", "INTEGER").withValue("status", "ACTIVE"));
      instance.getTable("document").withVirtualField(new QVirtualFieldMetaData("cf_rating", QFieldType.INTEGER).withLabel("Rating")
         .withIsQuerySelectable(true).withValueProvider(new QCodeReference(CustomFieldValueProvider.class)));
   }

   /*******************************************************************************
    ** Release transaction state and pooled connections before parent fixture cleanup.
    *******************************************************************************/
   @Override
   public void tearDown()
   {
      QContext.clearTransaction();
      ConnectionManager.closeConnectionProviders(instance);
      super.tearDown();
   }

   /*******************************************************************************
    ** A separate connection establishes committed visibility independently.
    *******************************************************************************/
   private Connection connect() throws Exception
   {
      return (DriverManager.getConnection("jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432)
         + "/postgres", "postgres", "eav-fixture-only"));
   }

   /*******************************************************************************
    ** Both vocabulary and assignments use the explicit transaction's visibility.
    *******************************************************************************/
   @ParameterizedTest
   @ValueSource(booleans = {false, true})
   void tagLabelsSeePendingVocabularyAndCompletion(boolean commit) throws Exception
   {
      instance.getTable("document").withVirtualField(new QVirtualFieldMetaData("collaborationTags", QFieldType.STRING).withLabel("Tags")
         .withIsQuerySelectable(true).withPossibleValueSourceName(CollaborationTables.TAG).withShouldTranslatePossibleValues(false)
         .withValueProvider(new QCodeReference(com.kingsrook.qbits.collaboration.tags.TagValueProvider.class)));
      var tags = new com.kingsrook.qbits.collaboration.tags.TagsService();
      try(var transaction = new RDBMSTransaction(connect()))
      {
         QContext.setTransaction(transaction);
         var tag = tags.create("document", "Pending transaction label", null);
         tags.apply("document", 1, java.util.List.of(tag.id()), java.util.List.of());
         QContext.clearTransaction();
         assertThat(QContext.getQBackendTransaction()).isNull();
         var pending = new QueryAction().execute(new QueryInput("document").withFieldNamesToInclude(Set.of("collaborationTags"))
            .withShouldTranslatePossibleValues(true).withShouldGenerateDisplayValues(true).withTransaction(transaction)).getRecords();
         assertThat(pending).hasSize(1);
         assertThat(pending.getFirst().getValues()).containsOnlyKeys("collaborationTags").containsEntry("collaborationTags", "Pending transaction label");
         assertThat(pending.getFirst().getDisplayValue("collaborationTags")).isEqualTo("Pending transaction label");
         assertThat(new QueryAction().execute(new QueryInput("document")).getRecords().getFirst().getValue("collaborationTags")).isNull();
         if(commit)
         {
            transaction.commit();
         }
         else
         {
            transaction.rollback();
         }
      }
      assertThat(new QueryAction().execute(new QueryInput("document")).getRecords().getFirst().getValue("collaborationTags"))
         .isEqualTo(commit ? "Pending transaction label" : null);
   }

   /*******************************************************************************
    ** Native sub-queries: a reader whom the host does not let query the tag or
    ** value tables still searches the fields of the parent table. Tag and custom
    ** field terms match nothing and nothing is refused; an explicit Tags criterion
    ** stays refused; a reader who holds the permission searches as before. The
    ** parent has a text key, which PostgreSQL compares with the text record id.
    *******************************************************************************/
   @Test
   void searchSurvivesHostProtectedCollaborationTables() throws Exception
   {
      instance.addTable(new QTableMetaData().withName("asset").withLabel("Assets").withBackendName("memory").withPrimaryKeyField("id")
         .withPermissionRules(new QPermissionRules().withLevel(PermissionLevel.READ_WRITE_PERMISSIONS))
         .withField(new QFieldMetaData("id", QFieldType.STRING)).withField(new QFieldMetaData("title", QFieldType.STRING))
         .withRecordLabelFormatAndFields("%s", "title"));
      try(Connection connection = connect(); var sql = connection.createStatement())
      {
         sql.execute("CREATE TABLE asset (id VARCHAR(40) PRIMARY KEY, title TEXT)");
         sql.execute("INSERT INTO asset VALUES ('A1', 'Visible'), ('A2', 'Other')");
      }
      login("alice", "asset.read", "asset.write");
      CollaborationRecords.insert(CollaborationTables.FIELD_DEFINITION, new QRecord().withValue("tableName", "asset").withValue("name", "note")
         .withValue("label", "Note").withValue("type", "STRING").withValue("status", "ACTIVE").withValue("maxLength", 30).withValue("searchable", true));
      CollaborationRecords.insert(CollaborationTables.FIELD_VALUE, new QRecord().withValue("tableName", "asset").withValue("recordId", "A2")
         .withValue("fieldName", "note").withValue("valueText", "Quarterly").withValue("parentDeleted", false));
      instance.getTable("asset").withVirtualField(new QVirtualFieldMetaData("collaborationTags", QFieldType.STRING).withLabel("Tags")
         .withIsQueryCriteria(true).withIsQuerySelectable(true).withPossibleValueSourceName(CollaborationTables.TAG).withShouldTranslatePossibleValues(false)
         .withValueProvider(new QCodeReference(TagValueProvider.class)).withCriteriaExpander(new QCodeReference(TagCriteriaExpander.class)));
      instance.getTable("asset").withVirtualField(new QVirtualFieldMetaData("cf_note", QFieldType.STRING).withLabel("Note").withIsEditable(false)
         .withIsQueryCriteria(true).withIsQuerySelectable(true).withValueProvider(new QCodeReference(CustomFieldValueProvider.class))
         .withCriteriaExpander(new QCodeReference(FieldCriteriaExpander.class)));
      instance.getTable("asset").withSearchFields(new ArrayList<>(List.of("title", "collaborationTags", "cf_note")));
      var tags = new TagsService();
      var tag = tags.create("asset", "Urgent", null);
      tags.apply("asset", "A1", List.of(tag.id()), List.of());
      QQueryFilter tagCriteria = new QQueryFilter().withCriteria("collaborationTags", QCriteriaOperator.EQUALS, tag.id());
      assertThat(search("Visible")).containsExactly("A1");
      assertThat(search("Urgent")).containsExactly("A1");
      assertThat(search("#urgent")).containsExactly("A1");
      assertThat(search("Quarterly")).containsExactly("A2");
      assertThat(new QueryAction().execute(new QueryInput("asset").withFilter(tagCriteria)).getRecords()).hasSize(1);

      SearchWithoutCollaborationReadTest.protect(instance, CollaborationTables.RECORD_TAG, CollaborationTables.TAG, CollaborationTables.FIELD_VALUE);
      assertThat(search("Visible")).containsExactly("A1");
      assertThat(search("Urgent")).isEmpty();
      assertThat(search("#urgent")).isEmpty();
      assertThat(search("Quarterly")).isEmpty();
      assertThatThrownBy(() -> new QueryAction().execute(new QueryInput("asset").withFilter(tagCriteria))).isInstanceOf(QPermissionDeniedException.class);

      login("alice", "asset.read", "asset.write", CollaborationPermissions.VIEW);
      assertThat(search("Visible")).containsExactly("A1");
      assertThat(search("Urgent")).containsExactly("A1");
      assertThat(search("#urgent")).containsExactly("A1");
      assertThat(search("Quarterly")).containsExactly("A2");
      assertThat(new QueryAction().execute(new QueryInput("asset").withFilter(tagCriteria)).getRecords()).hasSize(1);
   }

   /*******************************************************************************
    ** Global record search as a signed-in person, limited to the text-keyed table.
    *******************************************************************************/
   private List<String> search(String term) throws Exception
   {
      return (new RecordSearchAction().execute(new RecordSearchInput().withTableNames(List.of("asset")).withSearchTerm(term).withInputSource(QInputSource.USER))
         .getResults().stream().map(result -> String.valueOf(result.getRecordId())).sorted().toList());
   }

   /*******************************************************************************
    ** Explicit query transactions see pending values even without thread context.
    *******************************************************************************/
   @ParameterizedTest
   @ValueSource(booleans = {false, true})
   void explicitTransactionSeesPendingValueAndCompletion(boolean commit) throws Exception
   {
      try(var transaction = new RDBMSTransaction(connect()))
      {
         QContext.setTransaction(transaction);
         CollaborationRecords.insert(CollaborationTables.FIELD_VALUE, new QRecord().withValue("tableName", "document").withValue("recordId", "1")
            .withValue("fieldName", "rating").withValue("valueNumber", 42).withValue("parentDeleted", false));
         QContext.clearTransaction();
         assertThat(QContext.getQBackendTransaction()).isNull();
         var pending = new QueryAction().execute(new QueryInput("document").withFieldNamesToInclude(Set.of("cf_rating"))
            .withTransaction(transaction)).getRecords();
         assertThat(pending).hasSize(1);
         assertThat(pending.getFirst().getValues()).containsOnlyKeys("cf_rating").containsEntry("cf_rating", 42);
         assertThat(new QueryAction().execute(new QueryInput("document")).getRecords().getFirst().getValue("cf_rating")).isNull();
         if(commit)
         {
            transaction.commit();
         }
         else
         {
            transaction.rollback();
         }
      }
      assertThat(new QueryAction().execute(new QueryInput("document")).getRecords().getFirst().getValue("cf_rating")).isEqualTo(commit ? 42 : null);
   }
}
