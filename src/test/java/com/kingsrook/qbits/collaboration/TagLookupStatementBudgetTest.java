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


import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import com.kingsrook.qbits.collaboration.model.CollaborationTables;
import com.kingsrook.qbits.collaboration.permissions.CollaborationPermissions;
import com.kingsrook.qbits.collaboration.tags.TagEntry;
import com.kingsrook.qbits.collaboration.tags.TaggedTables;
import com.kingsrook.qbits.collaboration.tags.TagsService;
import com.kingsrook.qqq.backend.core.actions.QBackendTransaction;
import com.kingsrook.qqq.backend.core.actions.collaboration.RuntimeMetaDataOverlay;
import com.kingsrook.qqq.backend.core.actions.tables.GetAction;
import com.kingsrook.qqq.backend.core.actions.tables.QueryAction;
import com.kingsrook.qqq.backend.core.actions.tables.UpdateAction;
import com.kingsrook.qqq.backend.core.cluster.ClusterCacheAudit;
import com.kingsrook.qqq.backend.core.cluster.ClusterCaches;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.model.actions.AbstractActionInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.get.GetInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.insert.InsertInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QueryInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.update.UpdateInput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.collaboration.RecordReferenceSecurityConfig;
import com.kingsrook.qqq.backend.core.modules.backend.implementations.memory.MemoryRecordStore;
import com.kingsrook.qqq.backend.core.utils.lambdas.UnsafeVoidVoidMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;


/*******************************************************************************
 ** Count the backend queries this qbit adds to ordinary reads of a host table.
 ** Every backend query is one SQL statement (and one pool checkout) on an RDBMS
 ** backend, and core selects the Tags field for every read that names no fields:
 ** a table nobody tagged must not pay for it, and a tagged table pays per page.
 **
 ** Before TaggedTables (1.2.0-RC.2), with 600 added parents: a 602-row list ran
 ** 2 assignment queries, 600 gets ran 600 and 100 single-record updates ran 100.
 *******************************************************************************/
class TagLookupStatementBudgetTest extends PersonalServiceFixture
{
   private static final int PARENTS = 600;

   private final TagsService tags = new TagsService();



   /*******************************************************************************
    ** 600 more visible parents, and the Tags field every enabled table receives.
    *******************************************************************************/
   @BeforeEach
   void parents() throws Exception
   {
      List<QRecord> parents = new ArrayList<>();
      for(int id = 4; id <= PARENTS + 3; id++)
      {
         parents.add(new QRecord().withValue("id", id).withValue("title", "Document " + id).withValue("tenant", "a"));
      }
      MemoryRecordStore.getInstance().insert(new InsertInput("document").withRecords(parents), true);
      RuntimeMetaDataOverlay.refresh(instance);
      assertThat(instance.getTable("document").getVirtualFields()).containsKey("collaborationTags");
   }



   /*******************************************************************************
    ** A table nobody tagged: one probe, then lists, per-record gets and per-record
    ** updates (which read the stored record first) add nothing at all.
    *******************************************************************************/
   @Test
   void untaggedTableCostsOneProbeThenNothing() throws Exception
   {
      assertThat(collaborationQueries(this::listWithoutTags)).isEqualTo(Map.of(CollaborationTables.RECORD_TAG, 1L));
      assertThat(collaborationQueries(this::listWithoutTags)).isEmpty();
      assertThat(collaborationQueries(() ->
      {
         for(int id = 4; id <= PARENTS + 3; id++)
         {
            assertThat(new GetAction().executeForRecord(new GetInput("document").withPrimaryKey(id)).getValue("collaborationTags")).isNull();
         }
      })).isEmpty();
      assertThat(collaborationQueries(() ->
      {
         for(int id = 4; id <= 103; id++)
         {
            new UpdateAction().execute(new UpdateInput("document").withRecords(List.of(new QRecord().withValue("id", id).withValue("title", "Renamed " + id))));
         }
      })).isEmpty();
   }



   /*******************************************************************************
    ** A tagged table: one assignment lookup and one vocabulary lookup per 500
    ** parents, however many records the caller asked for, plus the probe whenever
    ** the node has to ask again.
    *******************************************************************************/
   @Test
   void taggedTableCostsOneLookupPerPage() throws Exception
   {
      TagEntry tag = tags.create("document", "Boundary", null);
      tags.apply("document", 1, List.of(tag.id()), List.of());
      tags.apply("document", 504, List.of(tag.id()), List.of());
      assertThat(collaborationQueries(() -> assertThat(taggedIds()).containsExactlyInAnyOrder(1, 504)))
         .isEqualTo(Map.of(CollaborationTables.RECORD_TAG, 2L, CollaborationTables.TAG, 2L));
      ClusterCaches.invalidate(TaggedTables.CACHE_NAME);
      assertThat(collaborationQueries(() -> assertThat(taggedIds()).containsExactlyInAnyOrder(1, 504)))
         .isEqualTo(Map.of(CollaborationTables.RECORD_TAG, 3L, CollaborationTables.TAG, 2L));
   }



   /*******************************************************************************
    ** A table's first assignment shows at once on the node that wrote it, and the
    ** last removal leaves the field empty again.
    *******************************************************************************/
   @Test
   void firstAssignmentShowsAtOnce() throws Exception
   {
      listWithoutTags();
      TagEntry tag = tags.create("document", "Urgent", null);
      tags.apply("document", 2, List.of(tag.id()), List.of());
      assertThat(taggedIds()).containsExactly(2);
      assertThat(new GetAction().executeForRecord(new GetInput("document").withPrimaryKey(2)).getValueString("collaborationTags")).isEqualTo("Urgent");
      tags.apply("document", 2, List.of(), List.of(tag.id()));
      listWithoutTags();
   }



   /*******************************************************************************
    ** The answer is forgotten when the assignment is written, so its transaction
    ** reads its own tag (the service already asked again, so the list does not),
    ** and again when it commits, so a probe that ran in between and could not see
    ** the assignment yet does not outlive the commit.
    *******************************************************************************/
   @Test
   void commitForgetsAgain() throws Exception
   {
      listWithoutTags();
      TagEntry tag = tags.create("document", "Urgent", null);
      QBackendTransaction transaction = new QBackendTransaction();
      QContext.setTransaction(transaction);
      try
      {
         tags.apply("document", 2, List.of(tag.id()), List.of());
         assertThat(assignmentQueries(() -> assertThat(taggedIds()).containsExactly(2))).isEqualTo(2L);
         transaction.commit();
      }
      finally
      {
         QContext.clearTransaction();
      }
      assertThat(assignmentQueries(() -> assertThat(taggedIds()).containsExactly(2))).isEqualTo(3L);
   }



   /*******************************************************************************
    ** An assignment this node did not write (another node, or SQL outside QQQ)
    ** shows when the ClusterBus says so.
    *******************************************************************************/
   @Test
   void anotherNodesAssignmentShowsAfterClusterInvalidation() throws Exception
   {
      listWithoutTags();
      assignOutsideThisNode(tags.create("document", "Elsewhere", null));
      listWithoutTags();
      ClusterCaches.invalidateKey(TaggedTables.CACHE_NAME, "document");
      assertThat(taggedIds()).containsExactly(1);

      ClusterCaches.invalidate(TaggedTables.CACHE_NAME);
      assertThat(assignmentQueries(() -> assertThat(taggedIds()).containsExactly(1))).isEqualTo(3L);
   }



   /*******************************************************************************
    ** Without a cluster transport the timeout is the bound, and 0 turns the
    ** memory off: every read looks, as before.
    *******************************************************************************/
   @Test
   void timeoutBoundsWhatNoEventReachesAndZeroDisables() throws Exception
   {
      config.withTagLookupCacheSeconds(1);
      listWithoutTags();
      assignOutsideThisNode(tags.create("document", "Elsewhere", null));
      listWithoutTags();
      Thread.sleep(1100);
      assertThat(taggedIds()).containsExactly(1);

      config.withTagLookupCacheSeconds(0);
      assertThat(assignmentQueries(() -> assertThat(taggedIds()).containsExactly(1))).isEqualTo(2L);

      List<String> errors = new ArrayList<>();
      config.withTagLookupCacheSeconds(-1).validate(instance, errors);
      assertThat(errors).contains("tagLookupCacheSeconds must be 0 (off) or more");
   }



   /*******************************************************************************
    ** The remembered answer is the same for every session: a caller who may not
    ** see a table's only tagged record must not hide its tags from one who may.
    *******************************************************************************/
   @Test
   void answerDoesNotDependOnTheCallersRowAccess() throws Exception
   {
      config.withMirroredSecurityKeyTypes(List.of("tenant"));
      RecordReferenceSecurityConfig.of(instance).withMirroredSecurityKeyTypes(List.of("tenant"));
      for(var table : instance.getTables().values())
      {
         CoreCollaboration.reference(table, config);
      }
      QContext.getQSession().withSecurityKeyValue("allTenants", true);
      TagEntry tag = tags.create("document", "Secret", null);
      tags.apply("document", 3, List.of(tag.id()), List.of());
      assertThat(CollaborationRecords.cleanupQuery(CollaborationTables.RECORD_TAG, new QQueryFilter()).getFirst().getValueString("lockKey_tenant")).isEqualTo("b");

      login("alice");
      ClusterCaches.invalidate(TaggedTables.CACHE_NAME);
      assertThat(assignmentQueries(this::listWithoutTags)).isEqualTo(3L);
      QContext.getQSession().getSecurityKeyValues().put("tenant", new ArrayList<>(List.of("b")));
      assertThat(new QueryAction().execute(new QueryInput("document")).getRecords()).extracting(row -> row.getValueString("collaborationTags")).containsExactly("Secret");
   }



   /*******************************************************************************
    ** Browsing one of this qbit's child tables authorizes each distinct parent
    ** once, not once per row (61 rows on two parents ran 61 parent reads before).
    *******************************************************************************/
   @Test
   void childRowsSharingAParentCostOneParentLookup() throws Exception
   {
      List<QRecord> tasks = new ArrayList<>();
      for(int id = 1; id <= 61; id++)
      {
         tasks.add(new QRecord().withValue("id", id).withValue("tableName", "document").withValue("recordId", id == 61 ? "2" : "1")
            .withValue("title", "Task " + id).withValue("assigneeUserId", "alice").withValue("createdByUserId", "alice")
            .withValue("status", "OPEN").withValue("parentDeleted", false));
      }
      MemoryRecordStore.getInstance().insert(new InsertInput(CollaborationTables.TASK).withRecords(tasks), true);
      login("alice", CollaborationPermissions.VIEW);
      assertThat(backendQueries(() -> assertThat(new QueryAction().execute(new QueryInput(CollaborationTables.TASK)).getRecords()).hasSize(61)).get("document")).isEqualTo(2L);
   }



   /*******************************************************************************
    ** A static cache that is not registered would go stale on the other nodes.
    *******************************************************************************/
   @Test
   void cachesAreRegisteredForClusterInvalidation() throws Exception
   {
      listWithoutTags();
      assertThat(ClusterCacheAudit.unregisteredStaticCaches("com.kingsrook.qbits.collaboration.tags")).isEmpty();
   }



   /*******************************************************************************
    ** Every visible parent, none of them tagged.
    *******************************************************************************/
   private void listWithoutTags() throws Exception
   {
      assertThat(new QueryAction().execute(new QueryInput("document")).getRecords()).hasSize(PARENTS + 2)
         .allSatisfy(row -> assertThat(row.getValue("collaborationTags")).isNull());
   }



   /*******************************************************************************
    ** The ids of the visible parents that carry a tag label.
    *******************************************************************************/
   private List<Integer> taggedIds() throws Exception
   {
      return (new QueryAction().execute(new QueryInput("document")).getRecords().stream()
         .filter(row -> row.getValue("collaborationTags") != null).map(row -> row.getValueInteger("id")).toList());
   }



   /*******************************************************************************
    ** Store an assignment for document 1 without any action or listener running.
    *******************************************************************************/
   private void assignOutsideThisNode(TagEntry tag) throws Exception
   {
      MemoryRecordStore.getInstance().insert(new InsertInput(CollaborationTables.RECORD_TAG).withRecords(List.of(new QRecord()
         .withValue("tableName", "document").withValue("recordId", "1").withValue("tagId", tag.id())
         .withValue("createdByUserId", "alice").withValue("parentDeleted", false))), true);
   }



   /*******************************************************************************
    ** Backend queries against the assignment table while the work runs.
    *******************************************************************************/
   private long assignmentQueries(UnsafeVoidVoidMethod<Exception> work) throws Exception
   {
      return (collaborationQueries(work).getOrDefault(CollaborationTables.RECORD_TAG, 0L));
   }



   /*******************************************************************************
    ** Backend queries against this qbit's tables while the work runs, by table.
    *******************************************************************************/
   private Map<String, Long> collaborationQueries(UnsafeVoidVoidMethod<Exception> work) throws Exception
   {
      Map<String, Long> result = backendQueries(work);
      result.keySet().removeIf(table -> !table.startsWith(CollaborationQBitConfig.TABLE_NAME_PREFIX));
      return (result);
   }



   /*******************************************************************************
    ** Every backend query while the work runs, by table.
    *******************************************************************************/
   private Map<String, Long> backendQueries(UnsafeVoidVoidMethod<Exception> work) throws Exception
   {
      MemoryRecordStore.resetStatistics();
      MemoryRecordStore.setCollectStatistics(true);
      try
      {
         work.run();
         Map<String, Long> result = new TreeMap<>();
         List<AbstractActionInput> inputs = MemoryRecordStore.getActionInputs().get(QueryInput.class);
         for(AbstractActionInput input : inputs == null ? List.<AbstractActionInput>of() : inputs)
         {
            result.merge(((QueryInput) input).getTableName(), 1L, Long::sum);
         }
         return (result);
      }
      finally
      {
         MemoryRecordStore.setCollectStatistics(false);
         MemoryRecordStore.resetStatistics();
      }
   }
}
