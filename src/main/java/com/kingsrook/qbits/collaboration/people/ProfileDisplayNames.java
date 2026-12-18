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

package com.kingsrook.qbits.collaboration.people;


import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.kingsrook.qqq.backend.core.actions.profile.UserProfiles;
import com.kingsrook.qqq.backend.core.actions.tables.QueryAction;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.jobs.SystemScope;
import com.kingsrook.qqq.backend.core.logging.QLogger;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QCriteriaOperator;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QFilterCriteria;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.profile.UserProfilesMetaData;
import com.kingsrook.qqq.backend.core.utils.StringUtils;


/*******************************************************************************
 ** The display name a person chose in Preferences > Profile (the core user
 ** profile, QQQ 4.1.0-RC.17+, QRun-IO/qqq#1238). Names of other users are read
 ** the way core reads avatars: as the system, because a display name is visible
 ** to every signed-in user. When the profile is not installed, has no row for a
 ** person, or the person left the name blank, the person is simply absent from
 ** the result and the caller falls back (directory row, then the session's
 ** user full name, then the user id). A profile problem never fails the caller.
 *******************************************************************************/
public final class ProfileDisplayNames
{
   private static final QLogger LOG = QLogger.getLogger(ProfileDisplayNames.class);

   public static final String FIELD_NAME = "displayName";



   /*******************************************************************************
    ** Static operations only.
    *******************************************************************************/
   private ProfileDisplayNames()
   {
   }



   /*******************************************************************************
    ** The non-blank profile display names of the given users, keyed by user id;
    ** users without one are left out. Queries are bounded to at most
    ** UserProfilesMetaData.MAX_LOOKUP_USER_IDS ids each.
    *******************************************************************************/
   public static Map<String, String> lookup(Collection<String> userIds)
   {
      Map<String, String> names = new LinkedHashMap<>();
      if(userIds == null)
      {
         return (names);
      }
      try
      {
         UserProfilesMetaData settings = UserProfiles.settings();
         List<String>         ids      = userIds.stream().filter(StringUtils::hasContent).distinct().toList();
         if(settings == null || ids.isEmpty())
         {
            return (names);
         }
         for(int from = 0; from < ids.size(); from += UserProfilesMetaData.MAX_LOOKUP_USER_IDS)
         {
            List<String> chunk = new ArrayList<>(ids.subList(from, Math.min(ids.size(), from + UserProfilesMetaData.MAX_LOOKUP_USER_IDS)));
            List<QRecord> rows = SystemScope.call(() -> QueryAction.execute(settings.getTableName(),
               new QQueryFilter(new QFilterCriteria("userId", QCriteriaOperator.IN, chunk))));
            for(QRecord row : rows)
            {
               String name = row.getValueString(FIELD_NAME);
               if(StringUtils.hasContent(name) && !name.isBlank())
               {
                  names.put(row.getValueString("userId"), name.strip());
               }
            }
         }
      }
      catch(QException | RuntimeException e)
      {
         LOG.warn("Could not read profile display names; falling back to directory names", e);
      }
      return (names);
   }



   /*******************************************************************************
    ** The profile display name of one user, or null.
    *******************************************************************************/
   public static String lookup(String userId)
   {
      return (userId == null ? null : lookup(List.of(userId)).get(userId));
   }
}
