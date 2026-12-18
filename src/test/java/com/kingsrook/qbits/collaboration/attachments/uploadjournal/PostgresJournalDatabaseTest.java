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


package com.kingsrook.qbits.collaboration.attachments.uploadjournal;


import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;


/*******************************************************************************
 ** The torn-page decision of the PostgreSQL journal qualification, without a
 ** database: the rule is a pure function of the observed full_page_writes value
 ** and the Aurora detection column. The real-server cases, including the
 ** detection column itself, are in the opt-in PostgresUploadJournalTest.
 *******************************************************************************/
class PostgresJournalDatabaseTest
{

   /*******************************************************************************
    ** "on" qualifies everywhere; "off" qualifies only on Amazon Aurora PostgreSQL.
    *******************************************************************************/
   @Test
   void fullPageWritesOffIsAcceptedOnlyOnAurora()
   {
      assertThat(PostgresJournalDatabase.tornPagesPrevented("on", false)).isTrue();
      assertThat(PostgresJournalDatabase.tornPagesPrevented("on", true)).isTrue();
      assertThat(PostgresJournalDatabase.tornPagesPrevented("off", true)).isTrue();
      assertThat(PostgresJournalDatabase.tornPagesPrevented("off", false)).isFalse();
   }



   /*******************************************************************************
    ** Anything that is neither "on" nor Aurora's "off" is refused, Aurora or not:
    ** a missing value, another spelling or an unexpected value.
    *******************************************************************************/
   @Test
   void unknownFullPageWritesValuesAreRefused()
   {
      for(boolean aurora : new boolean[] { false, true })
      {
         assertThat(PostgresJournalDatabase.tornPagesPrevented(null, aurora)).isFalse();
         assertThat(PostgresJournalDatabase.tornPagesPrevented("", aurora)).isFalse();
         assertThat(PostgresJournalDatabase.tornPagesPrevented("OFF", aurora)).isFalse();
         assertThat(PostgresJournalDatabase.tornPagesPrevented("ON", aurora)).isFalse();
         assertThat(PostgresJournalDatabase.tornPagesPrevented("false", aurora)).isFalse();
      }
   }



   /*******************************************************************************
    ** The settings query detects Aurora only through to_regprocedure, as its last
    ** column. It never calls aurora_version() directly, which would abort the
    ** transaction on stock PostgreSQL.
    *******************************************************************************/
   @Test
   void settingsQueryDetectsAuroraOnlyThroughToRegprocedure()
   {
      String detection = "to_regprocedure('aurora_version()') IS NOT NULL";
      assertThat(PostgresJournalDatabase.SETTINGS).endsWith(", " + detection);
      assertThat(PostgresJournalDatabase.SETTINGS.replace(detection, "")).doesNotContain("aurora");
   }
}
