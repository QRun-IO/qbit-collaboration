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


package com.kingsrook.qbits.collaboration.security;

import java.io.Serializable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.kingsrook.qbits.collaboration.CollaborationQBitConfig;
import com.kingsrook.qqq.backend.core.actions.permissions.PermissionEnforcement;
import com.kingsrook.qqq.backend.core.actions.permissions.PermissionsHelper;
import com.kingsrook.qqq.backend.core.actions.permissions.TablePermissionSubType;
import com.kingsrook.qqq.backend.core.actions.records.features.RecordFeaturePermissions;
import com.kingsrook.qqq.backend.core.actions.records.references.RecordReferenceSecurityHelper;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.exceptions.QNotFoundException;
import com.kingsrook.qqq.backend.core.exceptions.QPermissionDeniedException;
import com.kingsrook.qqq.backend.core.exceptions.QValueException;
import com.kingsrook.qqq.backend.core.model.actions.tables.get.GetInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QueryInput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.collaboration.RecordFeature;
import com.kingsrook.qqq.backend.core.model.metadata.tables.QTableMetaData;
import com.kingsrook.qqq.backend.core.utils.ValueUtils;

/*******************************************************************************
 ** Thin service boundary over the core collaboration contracts: parent visibility
 ** (RecordReferenceSecurityHelper) and record capabilities (RecordFeaturePermissions).
 ** It holds no authorization rule of its own beyond excluding collaboration tables.
 *******************************************************************************/
public final class ParentRecordAccess
{
   /*******************************************************************************
    ** Static operations only.
    *******************************************************************************/
   private ParentRecordAccess()
   {
   }

   /*******************************************************************************
    ** Exclude collaboration tables to avoid recursive references.
    *******************************************************************************/
   public static boolean canReadTable(String tableName)
   {
      QTableMetaData table = tableName == null ? null : QContext.getQInstance().getTable(tableName);
      return (table != null && table.getPrimaryKeyField() != null && !tableName.startsWith(CollaborationQBitConfig.TABLE_NAME_PREFIX)
         && PermissionsHelper.hasTablePermission(new GetInput(tableName), tableName, TablePermissionSubType.READ));
   }

   /*******************************************************************************
    ** Whether core would let the current session query every one of these tables.
    ** This is the table READ check, asked with an enforced query input, that core
    ** applies to the tables of a sub-query. A host may protect this qbit's tables
    ** more strictly than their defaults; a filter that reaches them through a
    ** sub-query is then refused as a whole.
    *******************************************************************************/
   public static boolean sessionMayQuery(String... tableNames)
   {
      for(String tableName : tableNames)
      {
         QueryInput probe = new QueryInput(tableName);
         probe.setPermissionEnforcement(PermissionEnforcement.ENFORCE);
         if(!PermissionsHelper.hasTablePermission(probe, tableName, TablePermissionSubType.READ))
         {
            return (false);
         }
      }
      return (true);
   }

   /*******************************************************************************
    ** Get as the caller, enforcing table permissions and the parent's read locks.
    *******************************************************************************/
   public static QRecord requireVisibleParent(String tableName, Serializable recordId) throws QException
   {
      if(!canReadTable(tableName) || recordId == null)
      {
         throw (new QNotFoundException("Not found"));
      }
      try
      {
         var table = QContext.getQInstance().getTable(tableName);
         Serializable key = ValueUtils.getValueAsFieldType(table.getField(table.getPrimaryKeyField()).getType(), recordId);
         QRecord parent = RecordReferenceSecurityHelper.visibleParent(tableName, key, QContext.getQBackendTransaction());
         if(parent == null)
         {
            throw (new QNotFoundException("Not found"));
         }
         return (parent);
      }
      catch(QValueException e)
      {
         throw (new QNotFoundException("Not found"));
      }
   }

   /*******************************************************************************
    ** One result set's parent checks: rows that share a parent cost one lookup.
    ** The session and transaction do not change within the call that creates it,
    ** so never keep an instance beyond that call.
    *******************************************************************************/
   public static final class ResultSetParents
   {
      private final Map<List<String>, Boolean> visible = new HashMap<>();

      /*******************************************************************************
       ** Same outcome as ParentRecordAccess.requireVisibleParent for every row.
       *******************************************************************************/
      public void requireVisible(String tableName, String recordId) throws QException
      {
         List<String> parent = Arrays.asList(tableName, recordId);
         Boolean known = visible.get(parent);
         if(known == null)
         {
            try
            {
               requireVisibleParent(tableName, recordId);
               known = true;
            }
            catch(QNotFoundException expected)
            {
               known = false;
            }
            visible.put(parent, known);
         }
         if(!known)
         {
            throw (new QNotFoundException("Not found"));
         }
      }
   }

   /*******************************************************************************
    ** Core record capability checks include parent WRITE locks for implied grants.
    *******************************************************************************/
   public static void requireFeature(String tableName, Serializable recordId, String feature) throws QException
   {
      QRecord parent = requireVisibleParent(tableName, recordId);
      if(!RecordFeaturePermissions.checkRecordCapability(
         QContext.getQInstance().getTable(tableName), feature(feature), parent, QContext.getQBackendTransaction()))
      {
         throw (new QPermissionDeniedException("Permission denied for " + feature + "."));
      }
   }

   /*******************************************************************************
    ** Authorize vocabulary creation without requiring an arbitrary parent record.
    *******************************************************************************/
   public static void requireTableFeature(String tableName, String feature) throws QException
   {
      if(!canReadTable(tableName))
      {
         throw (new QNotFoundException("Not found"));
      }
      RecordFeaturePermissions.requireTableCapability(QContext.getQInstance().getTable(tableName), feature(feature));
   }

   /*******************************************************************************
    ** Map service operation suffixes to the core enum.
    *******************************************************************************/
   private static RecordFeature feature(String suffix)
   {
      return (Arrays.stream(RecordFeature.values())
         .filter(value -> suffix.equals(value.getPermissionSuffix())).findFirst().orElseThrow());
   }
}
