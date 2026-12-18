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


/*******************************************************************************
 ** Transport for collaboration notifications. The built-in adapters are
 ** AlertsCollaborationNotifier (core QAlerts.notify, the default when an alerts
 ** sink is installed) and EmailCollaborationNotifier (qbit-email); a host may
 ** configure its own with CollaborationQBitConfig.withNotifier.
 *******************************************************************************/
public interface CollaborationNotifier
{
   /*******************************************************************************
    ** Deliver a recipient-authorized notification.
    *******************************************************************************/
   void notify(CollaborationNotification n);

   /*******************************************************************************
    ** Legacy transports signal failure by throwing; adapters may explicitly refuse.
    *******************************************************************************/
   default boolean deliver(CollaborationNotification notification)
   {
      notify(notification);
      return (true);
   }
}
