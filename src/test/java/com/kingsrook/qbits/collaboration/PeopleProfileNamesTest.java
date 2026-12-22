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


import java.util.Arrays;
import java.util.List;
import java.util.Map;
import com.kingsrook.qbits.collaboration.model.CollaborationTables;
import com.kingsrook.qbits.collaboration.people.PeopleService;
import com.kingsrook.qbits.collaboration.people.ProfileDisplayNames;
import com.kingsrook.qqq.backend.core.actions.profile.UserProfileMetaDataProvider;
import com.kingsrook.qqq.backend.core.actions.tables.InsertAction;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.jobs.SystemScope;
import com.kingsrook.qqq.backend.core.model.actions.tables.insert.InsertInput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.session.QSession;
import com.kingsrook.qqq.backend.core.model.session.QUser;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;


/*******************************************************************************
 ** Comments, mentions and the people directory show the display name from
 ** Preferences > Profile (core user profile, QRun-IO/qqq#1238), falling back to the
 ** session user's full name, then the user id (QRun-IO/qbit-collaboration#32).
 *******************************************************************************/
class PeopleProfileNamesTest extends PersonalServiceFixture
{
   /*******************************************************************************
    ** The core profile table, as a host installs it.
    *******************************************************************************/
   private void installProfiles() throws Exception
   {
      new UserProfileMetaDataProvider().defineAll(instance, "memory", null);
      new com.kingsrook.qqq.backend.core.instances.QInstanceEnricher(instance).enrich();
   }



   /*******************************************************************************
    ** A profile row, written as the system (a user's own row is owner-locked).
    *******************************************************************************/
   private void profile(String userId, String displayName) throws Exception
   {
      SystemScope.call(() -> new InsertAction().execute(new InsertInput("user_profile")
         .withRecords(List.of(new QRecord().withValue("userId", userId).withValue("displayName", displayName)))));
   }



   /*******************************************************************************
    ** The session user, with the sign-in name the identity provider supplied.
    *******************************************************************************/
   private void loginAs(String id, String fullName)
   {
      QContext.init(instance, new QSession().withUser(new QUser().withIdReference(id).withFullName(fullName))
         .withPermissions("document.read", "document.write").withSecurityKeyValue("tenant", "a"));
   }



   /*******************************************************************************
    ** The directory row takes the profile name, not the sign-in name.
    *******************************************************************************/
   @Test
   void touchStoresTheProfileDisplayName() throws Exception
   {
      installProfiles();
      profile("alice", "Alice Profile");
      loginAs("alice", "alice@sign-in.example");
      new PeopleService().touch();
      assertThat(CollaborationRecords.query(CollaborationTables.USER, new com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter()))
         .singleElement().satisfies(row -> assertThat(row.getValueString("displayName")).isEqualTo("Alice Profile"));
   }



   /*******************************************************************************
    ** No profile row, or a blank name: the session user's full name; with none, the id.
    *******************************************************************************/
   @Test
   void touchFallsBackToTheSessionFullNameThenTheUserId() throws Exception
   {
      installProfiles();
      profile("blank", "  ");
      loginAs("noprofile", "No Profile");
      new PeopleService().touch();
      loginAs("blank", "Blank Profile");
      new PeopleService().touch();
      loginAs("nameless", null);
      new PeopleService().touch();
      assertThat(new PeopleService().displayNames(List.of("noprofile", "blank", "nameless")))
         .containsExactly(Map.entry("noprofile", "No Profile"), Map.entry("blank", "Blank Profile"), Map.entry("nameless", "nameless"));
   }



   /*******************************************************************************
    ** A comment author or mention target shows the profile name at once, even
    ** though the directory row still holds the older sign-in name.
    *******************************************************************************/
   @Test
   void displayNamesPreferTheProfileOverTheDirectory() throws Exception
   {
      installProfiles();
      CollaborationRecords.insert(CollaborationTables.USER, new QRecord().withValue("userId", "ann").withValue("displayName", "ann@sign-in.example").withValue("active", true));
      CollaborationRecords.insert(CollaborationTables.USER, new QRecord().withValue("userId", "bob").withValue("displayName", "Bob Directory").withValue("active", true));
      profile("ann", "Ann Lee");
      profile("bob", "");
      PeopleService people = new PeopleService();
      assertThat(people.displayName("ann")).isEqualTo("Ann Lee");
      assertThat(people.displayName("bob")).isEqualTo("Bob Directory");
      assertThat(people.displayName("ghost")).isEqualTo("ghost");
      assertThat(people.displayNames(Arrays.asList("ann", "bob", "ghost", null, "", "ann")))
         .containsExactly(Map.entry("ann", "Ann Lee"), Map.entry("bob", "Bob Directory"), Map.entry("ghost", "ghost"));
   }



   /*******************************************************************************
    ** Without the profile installed, names come from the directory as before and
    ** no lookup error reaches the caller.
    *******************************************************************************/
   @Test
   void profileNotInstalledChangesNothing() throws Exception
   {
      assertThat(ProfileDisplayNames.lookup(List.of("alice"))).isEmpty();
      assertThat(ProfileDisplayNames.lookup("alice")).isNull();
      assertThat(ProfileDisplayNames.lookup((String) null)).isNull();
      assertThat(ProfileDisplayNames.lookup((java.util.Collection<String>) null)).isEmpty();
      loginAs("alice", "Alice Full");
      new PeopleService().touch();
      assertThat(new PeopleService().displayName("alice")).isEqualTo("Alice Full");
   }
}
