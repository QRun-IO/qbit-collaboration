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


import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import com.kingsrook.qbits.collaboration.PersonalServiceFixture;
import com.kingsrook.qqq.backend.core.actions.records.references.UserSessionProviderInterface;
import com.kingsrook.qqq.backend.core.alerts.AlertResolution;
import com.kingsrook.qqq.backend.core.alerts.AlertSignal;
import com.kingsrook.qqq.backend.core.alerts.AlertSinkInterface;
import com.kingsrook.qqq.backend.core.alerts.AlertsInstanceMetaData;
import com.kingsrook.qqq.backend.core.alerts.NotificationAudience;
import com.kingsrook.qqq.backend.core.alerts.NotificationCategory;
import com.kingsrook.qqq.backend.core.alerts.NotificationSignal;
import com.kingsrook.qqq.backend.core.model.metadata.code.QCodeReference;
import com.kingsrook.qqq.backend.core.model.session.QSession;
import com.kingsrook.qqq.backend.core.model.session.QUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;


/*******************************************************************************
 ** Collaboration notifications through the core user-notification producer,
 ** QAlerts.notify (QRun-IO/qqq#1125), as the default when an alerts sink is
 ** installed (QRun-IO/qbit-collaboration#10).
 *******************************************************************************/
class AlertsCollaborationNotifierTest extends PersonalServiceFixture
{
   private static final List<NotificationSignal> NOTIFIED  = new CopyOnWriteArrayList<>();
   private static final Map<String, QSession>    SESSIONS  = new HashMap<>();
   private static final AtomicInteger            CONFIGURED = new AtomicInteger();



   /*******************************************************************************
    ** An alerts sink that keeps the user notifications it is given.
    *******************************************************************************/
   public static class CapturingSink implements AlertSinkInterface
   {
      /*******************************************************************************
       ** Not used by collaboration.
       *******************************************************************************/
      @Override
      public void raise(AlertSignal signal)
      {
      }



      /*******************************************************************************
       ** Not used by collaboration.
       *******************************************************************************/
      @Override
      public void resolve(AlertResolution resolution)
      {
      }



      /*******************************************************************************
       ** Not used by collaboration.
       *******************************************************************************/
      @Override
      public void heartbeat(String heartbeatKey, Instant at)
      {
      }



      /*******************************************************************************
       ** Keep the notification.
       *******************************************************************************/
      @Override
      public void notify(NotificationSignal signal)
      {
         NOTIFIED.add(signal);
      }
   }



   /*******************************************************************************
    ** Sessions for the recipients, so access is re-checked as them.
    *******************************************************************************/
   public static class TestSessions implements UserSessionProviderInterface
   {
      /*******************************************************************************
       ** The recipient's own session.
       *******************************************************************************/
      @Override
      public Optional<QSession> sessionForUser(String user)
      {
         return (Optional.ofNullable(SESSIONS.get(user)));
      }
   }



   /*******************************************************************************
    ** A transport a host configures itself.
    *******************************************************************************/
   public static class HostNotifier implements CollaborationNotifier
   {
      /*******************************************************************************
       ** Count the call.
       *******************************************************************************/
      @Override
      public void notify(CollaborationNotification n)
      {
         CONFIGURED.incrementAndGet();
      }
   }



   /*******************************************************************************
    ** Bob can read the document; nothing has been notified yet.
    *******************************************************************************/
   @BeforeEach
   void configure()
   {
      NOTIFIED.clear();
      CONFIGURED.set(0);
      SESSIONS.clear();
      for(String user : List.of("alice", "bob", "eve"))
      {
         SESSIONS.put(user, new QSession().withUser(new QUser().withIdReference(user)).withPermissions("document.read").withSecurityKeyValue("tenant", "a"));
      }
      config.withUserSessionProvider(new QCodeReference(TestSessions.class));
   }



   /*******************************************************************************
    ** No static state survives the test.
    *******************************************************************************/
   @AfterEach
   void clear()
   {
      NOTIFIED.clear();
      SESSIONS.clear();
   }



   /*******************************************************************************
    ** Install the alerts sink, as qbit-alerts does.
    *******************************************************************************/
   private void withAlertsSink()
   {
      AlertsInstanceMetaData.ofOrWithNew(instance).withSink(new QCodeReference(CapturingSink.class));
   }



   /*******************************************************************************
    ** A notification of a category for a recipient.
    *******************************************************************************/
   private CollaborationNotification notification(String recipient, CollaborationNotification.Category category, String eventId)
   {
      return (new CollaborationNotification(recipient, "You were mentioned in a comment", "a comment", category, "document", "1",
         "/app/document/1", eventId, "alice"));
   }



   /*******************************************************************************
    ** With an alerts sink installed and no notifier configured, one notification
    ** reaches the sink, addressed to exactly the one recipient, with the record link.
    *******************************************************************************/
   @Test
   void alertsIsTheDefaultWhenASinkIsInstalled() throws Exception
   {
      withAlertsSink();
      assertThat(config.getNotifier()).isNull();
      assertThat(AlertsCollaborationNotifier.isAvailable(instance)).isTrue();

      List<String> receipts = new ArrayList<>();
      Notifications.send(notification("bob", CollaborationNotification.Category.MENTION, "7"), () -> receipts.add("bob"));

      assertThat(receipts).containsExactly("bob");
      assertThat(NOTIFIED).singleElement().satisfies(signal ->
      {
         assertThat(signal.getTitle()).isEqualTo("You were mentioned in a comment");
         assertThat(signal.getBody()).isEqualTo("a comment");
         assertThat(signal.getAudience()).isEqualTo(NotificationAudience.user("bob"));
         assertThat(signal.getCategory()).isEqualTo(NotificationCategory.SYSTEM);
         assertThat(signal.getSourceName()).isEqualTo("qbit-collaboration");
         assertThat(signal.getSourceKey()).isEqualTo("collaboration:mention:7:bob");
         assertThat(signal.getSourceTableName()).isEqualTo("document");
         assertThat(signal.getSourceRecordId()).isEqualTo("1");
         assertThat(signal.getLink().getTableName()).isEqualTo("document");
         assertThat(signal.getLink().getRecordId()).isEqualTo("1");
         assertThat(signal.getAttributes()).containsEntry("kind", "mention").containsEntry("actorUserId", "alice");
      });
   }



   /*******************************************************************************
    ** A share is the SHARE category; a recipient who cannot read the record gets
    ** nothing, exactly as with every other transport.
    *******************************************************************************/
   @Test
   void shareCategoryAndRecipientAccessStillApply() throws Exception
   {
      withAlertsSink();
      SESSIONS.put("eve", new QSession().withUser(new QUser().withIdReference("eve")).withSecurityKeyValue("tenant", "a"));

      Notifications.send(notification("bob", CollaborationNotification.Category.SHARE, "3"));
      Notifications.send(notification("eve", CollaborationNotification.Category.SHARE, "3"));

      assertThat(NOTIFIED).singleElement().satisfies(signal ->
      {
         assertThat(signal.getAudience()).isEqualTo(NotificationAudience.user("bob"));
         assertThat(signal.getCategory()).isEqualTo(NotificationCategory.SHARE);
      });
   }



   /*******************************************************************************
    ** Without an alerts sink QAlerts would only log, so it is not chosen: the
    ** instance falls back (here to no transport) and no receipt runs.
    *******************************************************************************/
   @Test
   void noSinkMeansNoAlertsTransport() throws Exception
   {
      assertThat(AlertsCollaborationNotifier.isAvailable(instance)).isFalse();
      AlertsInstanceMetaData.ofOrWithNew(instance);
      assertThat(AlertsCollaborationNotifier.isAvailable(instance)).isFalse();

      List<String> receipts = new ArrayList<>();
      Notifications.send(notification("bob", CollaborationNotification.Category.MENTION, "7"), () -> receipts.add("bob"));

      assertThat(NOTIFIED).isEmpty();
      assertThat(receipts).isEmpty();
   }



   /*******************************************************************************
    ** A configured notifier always wins over the alerts default.
    *******************************************************************************/
   @Test
   void aConfiguredNotifierWins() throws Exception
   {
      withAlertsSink();
      config.withNotifier(new QCodeReference(HostNotifier.class));

      Notifications.send(notification("bob", CollaborationNotification.Category.MENTION, "7"));

      assertThat(CONFIGURED.get()).isEqualTo(1);
      assertThat(NOTIFIED).isEmpty();
   }



   /*******************************************************************************
    ** Notices with no record, or no title or recipient, are handled without error.
    *******************************************************************************/
   @Test
   void signalsWithoutARecordUseThePathOrUrlAndEmptyNoticesAreRefused()
   {
      NotificationSignal path = AlertsCollaborationNotifier.signal(new CollaborationNotification("bob", "Title", null, CollaborationNotification.Category.FOLLOW, null, null, "/app/home"));
      assertThat(path.getLink().getPath()).isEqualTo("/app/home");
      assertThat(path.getSourceKey()).isNull();
      NotificationSignal url = AlertsCollaborationNotifier.signal(new CollaborationNotification("bob", "Title", null, CollaborationNotification.Category.TASK, null, null, "https://app.example.org/x"));
      assertThat(url.getLink().getUrl()).isEqualTo("https://app.example.org/x");

      AlertsCollaborationNotifier notifier = new AlertsCollaborationNotifier();
      assertThat(notifier.deliver(null)).isFalse();
      assertThat(notifier.deliver(new CollaborationNotification("", "Title", null, CollaborationNotification.Category.TASK, null, null, null))).isFalse();
      assertThat(notifier.deliver(new CollaborationNotification("bob", " ", null, CollaborationNotification.Category.TASK, null, null, null))).isFalse();
   }
}
