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

package com.kingsrook.qbits.collaboration.notify;


import com.kingsrook.qqq.backend.core.alerts.AlertLink;
import com.kingsrook.qqq.backend.core.alerts.AlertsInstanceMetaData;
import com.kingsrook.qqq.backend.core.alerts.NotificationAudience;
import com.kingsrook.qqq.backend.core.alerts.NotificationCategory;
import com.kingsrook.qqq.backend.core.alerts.NotificationSeverity;
import com.kingsrook.qqq.backend.core.alerts.NotificationSignal;
import com.kingsrook.qqq.backend.core.alerts.QAlerts;
import com.kingsrook.qqq.backend.core.model.metadata.QInstance;
import com.kingsrook.qqq.backend.core.utils.StringUtils;


/*******************************************************************************
 ** Delivers mention, share, follow and task notifications to the recipient
 ** through the core user-notification producer, QAlerts.notify (QRun-IO/qqq#1125).
 ** QAlerts is part of core, so this class adds no dependency. It is the default
 ** transport when the instance installs an alerts sink (for example qbit-alerts,
 ** whose sink keeps the recipient's notifications inbox); with no sink, QAlerts
 ** only logs, so Notifications picks another transport.
 **
 ** QAlerts never throws into the caller and defers the sink call until the
 ** caller's transaction commits (Notifications already delivers after commit and
 ** with no transaction in context), so a notification cannot describe a write that
 ** did not happen. The audience is exactly the one recipient, never a role or all
 ** users; Notifications has already re-checked that the recipient may read the
 ** record.
 *******************************************************************************/
public final class AlertsCollaborationNotifier implements CollaborationNotifier
{
   public static final String SOURCE_NAME = "qbit-collaboration";

   public static final String ATTRIBUTE_KIND  = "kind";
   public static final String ATTRIBUTE_ACTOR = "actorUserId";



   /*******************************************************************************
    ** True when the given instance installs an alerts sink, so QAlerts.notify
    ** reaches something more than the log.
    *******************************************************************************/
   public static boolean isAvailable(QInstance qInstance)
   {
      AlertsInstanceMetaData alerts = qInstance == null ? null : AlertsInstanceMetaData.of(qInstance);
      return (alerts != null && alerts.getSink() != null);
   }



   /*******************************************************************************
    ** Hand the notification to QAlerts.
    *******************************************************************************/
   @Override
   public void notify(CollaborationNotification n)
   {
      deliver(n);
   }



   /*******************************************************************************
    ** True once the signal is handed to QAlerts: it never reports a failure to its
    ** caller, so there is nothing more this boundary can learn.
    *******************************************************************************/
   @Override
   public boolean deliver(CollaborationNotification n)
   {
      if(n == null || !StringUtils.hasContent(n.recipientUserId()) || !StringUtils.hasContent(n.title()))
      {
         return (false);
      }
      QAlerts.notify(signal(n));
      return (true);
   }



   /*******************************************************************************
    ** The transport-neutral notification as a QAlerts signal.
    *******************************************************************************/
   static NotificationSignal signal(CollaborationNotification n)
   {
      NotificationSignal signal = new NotificationSignal(n.title())
         .withBody(n.body())
         .withSeverity(NotificationSeverity.INFO)
         .withCategory(n.category() == CollaborationNotification.Category.SHARE ? NotificationCategory.SHARE : NotificationCategory.SYSTEM)
         .withSourceName(SOURCE_NAME)
         .withSourceTableName(n.sourceTableName())
         .withSourceRecordId(n.sourceRecordId())
         .withAudience(NotificationAudience.user(n.recipientUserId()))
         .withAttribute(ATTRIBUTE_KIND, n.category() == null ? null : n.category().name().toLowerCase());

      if(StringUtils.hasContent(n.sourceId()))
      {
         ///////////////////////////////////////////////////////////////////////////////
         // one event, one recipient: lets a sink de-duplicate a redelivered event    //
         ///////////////////////////////////////////////////////////////////////////////
         signal.withSourceKey("collaboration:" + signal.getAttributes().get(ATTRIBUTE_KIND) + ":" + n.sourceId() + ":" + n.recipientUserId());
      }
      if(StringUtils.hasContent(n.actorUserId()))
      {
         signal.withAttribute(ATTRIBUTE_ACTOR, n.actorUserId());
      }

      if(n.sourceTableName() != null && n.sourceRecordId() != null)
      {
         signal.withLink(AlertLink.toRecord(n.sourceTableName(), n.sourceRecordId(), "Open the record"));
      }
      else if(StringUtils.hasContent(n.link()))
      {
         signal.withLink(n.link().startsWith("http") ? AlertLink.toUrl(n.link(), "Open") : AlertLink.toPath(n.link(), "Open"));
      }
      return (signal);
   }
}
