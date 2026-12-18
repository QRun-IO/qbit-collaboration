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


package com.kingsrook.qbits.collaboration.tags;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import com.kingsrook.qbits.collaboration.CollaborationRecords;
import com.kingsrook.qbits.collaboration.model.CollaborationTables;
import com.kingsrook.qqq.backend.core.actions.QBackendTransaction;
import com.kingsrook.qqq.backend.core.actions.tables.QueryAction;
import com.kingsrook.qqq.backend.core.cluster.ClusterBus;
import com.kingsrook.qqq.backend.core.cluster.ClusterCaches;
import com.kingsrook.qqq.backend.core.cluster.ClusterEvent;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QCriteriaOperator;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QueryInput;
import com.kingsrook.qqq.backend.core.model.metadata.QInstance;
import com.kingsrook.qqq.backend.core.utils.memoization.Memoization;

/*******************************************************************************
 ** Which host tables have any tag assignment at all. Every table with TAGS
 ** enabled carries the Tags field, so every read of such a table would otherwise
 ** look for assignments, including the tables nobody ever tagged.
 **
 ** Only that one fact per table is remembered, never a record's tags: a table
 ** known to have assignments is always read from the database. The answer is the
 ** same for every session (the probe ignores row locks and returns no data), so
 ** it cannot widen or narrow what a caller sees.
 **
 ** Each node keeps its own answers. An assignment written here clears the
 ** table's answer on this node at once and again after commit, and on the other
 ** nodes through the ClusterBus (memo-invalidate). The timeout bounds everything
 ** that event cannot reach: hosts without a cluster transport, writes made
 ** outside QQQ, and a probe that raced an uncommitted assignment.
 *******************************************************************************/
public final class TaggedTables
{
   public static final String CACHE_NAME = "collaboration.taggedTables";

   private static final int MAX_TABLES = 10_000;

   private static final Map<QInstance, Memoization<String, Boolean>> CACHES = ClusterCaches.shared(CACHE_NAME,
      new WeakHashMap<QInstance, Memoization<String, Boolean>>(), TaggedTables::clearAll, TaggedTables::clearTable);



   /*******************************************************************************
    ** Static lookups only.
    *******************************************************************************/
   private TaggedTables()
   {
   }



   /*******************************************************************************
    ** False only when the table is known to have no assignment. A failed probe is
    ** thrown, never remembered. With the cache disabled the answer is always true.
    *******************************************************************************/
   public static boolean mayHaveAssignments(String tableName, QBackendTransaction transaction) throws QException
   {
      Integer seconds = CollaborationRecords.config().getTagLookupCacheSeconds();
      if(seconds == null || seconds <= 0)
      {
         return (true);
      }
      return (cache(QContext.getQInstance(), seconds).getResultThrowing(tableName, name -> hasAssignments(name, transaction)).orElse(true));
   }



   /*******************************************************************************
    ** An assignment was written for this parent table. Forget the answer now, so
    ** the writing transaction reads its own assignment, and again after commit, so
    ** a probe that ran in between and saw nothing cannot outlive the commit.
    *******************************************************************************/
   public static void assignmentsChanged(String tableName, QBackendTransaction transaction)
   {
      QInstance instance = QContext.getQInstance();
      forget(instance, tableName);
      if(transaction != null)
      {
         transaction.addAfterCommitCallback(() -> forget(instance, tableName));
      }
   }



   /*******************************************************************************
    ** Clear on this node and tell the others; a transport failure is logged by the
    ** bus and the timeout covers the nodes that did not hear.
    *******************************************************************************/
   private static void forget(QInstance instance, String tableName)
   {
      ClusterBus.publish(instance, new ClusterEvent(ClusterEvent.TYPE_MEMO_INVALIDATE, CACHE_NAME, tableName));
   }



   /*******************************************************************************
    ** One indexed row at most, in the caller's transaction, as the same answer for
    ** every session: no row locks, no parent check and no customizers.
    *******************************************************************************/
   private static Boolean hasAssignments(String tableName, QBackendTransaction transaction) throws QException
   {
      QueryInput input = new QueryInput(CollaborationTables.RECORD_TAG).withTransaction(transaction).withFieldNamesToInclude(Set.of("id"))
         .withFilter(new QQueryFilter().withCriteria("tableName", QCriteriaOperator.EQUALS, tableName).withLimit(1));
      input.setTableMetaData(CollaborationRecords.cleanupMetadata(CollaborationTables.RECORD_TAG));
      input.withPermissionBypass("Tag provider asks only whether a table has any assignment.");
      return (!new QueryAction().execute(input).getRecords().isEmpty());
   }



   /*******************************************************************************
    ** The instance's answers, following the configured timeout.
    *******************************************************************************/
   private static Memoization<String, Boolean> cache(QInstance instance, int seconds)
   {
      synchronized(CACHES)
      {
         Memoization<String, Boolean> cache = CACHES.computeIfAbsent(instance, key -> new Memoization<String, Boolean>(MAX_TABLES).withMayStoreNullValues(false));
         cache.setTimeout(Duration.ofSeconds(seconds));
         return (cache);
      }
   }



   /*******************************************************************************
    ** Every instance in this JVM: an extra probe is cheaper than a stale answer.
    *******************************************************************************/
   private static List<Memoization<String, Boolean>> caches()
   {
      synchronized(CACHES)
      {
         return (List.copyOf(CACHES.values()));
      }
   }



   /*******************************************************************************
    ** ClusterCaches: forget every table.
    *******************************************************************************/
   private static void clearAll()
   {
      caches().forEach(Memoization::clear);
   }



   /*******************************************************************************
    ** ClusterCaches: forget one table.
    *******************************************************************************/
   private static void clearTable(String tableName)
   {
      caches().forEach(cache -> cache.clearKey(tableName));
   }
}
