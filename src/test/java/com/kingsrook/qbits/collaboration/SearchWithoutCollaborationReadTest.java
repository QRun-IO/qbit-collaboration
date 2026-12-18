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
import java.util.concurrent.ConcurrentHashMap;
import com.kingsrook.qbits.collaboration.customfields.CustomFieldValueProvider;
import com.kingsrook.qbits.collaboration.customfields.FieldCriteriaExpander;
import com.kingsrook.qbits.collaboration.model.CollaborationTables;
import com.kingsrook.qbits.collaboration.permissions.CollaborationPermissions;
import com.kingsrook.qbits.collaboration.tags.TagsService;
import com.kingsrook.qqq.backend.core.actions.collaboration.RuntimeMetaDataOverlay;
import com.kingsrook.qqq.backend.core.actions.customizers.QCodeLoader;
import com.kingsrook.qqq.backend.core.actions.permissions.CustomPermissionChecker;
import com.kingsrook.qqq.backend.core.actions.tables.QueryAction;
import com.kingsrook.qqq.backend.core.actions.tables.RecordSearchAction;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.exceptions.QPermissionDeniedException;
import com.kingsrook.qqq.backend.core.model.actions.AbstractActionInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.QInputSource;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QCriteriaOperator;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QQueryFilter;
import com.kingsrook.qqq.backend.core.model.actions.tables.query.QueryInput;
import com.kingsrook.qqq.backend.core.model.actions.tables.search.RecordSearchInput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.QInstance;
import com.kingsrook.qqq.backend.core.model.metadata.code.QCodeReference;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QFieldType;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QVirtualFieldMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.permissions.MetaDataWithPermissionRules;
import com.kingsrook.qqq.backend.core.utils.ValueUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/*******************************************************************************
 ** Record search for a person who may read a table, on a host that does not let
 ** that person query the tag or custom field value tables: no tag or custom
 ** field matches, never a refused search.
 *******************************************************************************/
class SearchWithoutCollaborationReadTest extends PersonalServiceFixture
{
   private int tagId;



   /***************************************************************************
    ** Document 1 is tagged "Urgent"; document 2 has the searchable custom field
    ** "note" set to "Quarterly". Titles are searchable too. The Tags field is the
    ** real contribution; the custom field is the virtual field contributed for a
    ** backend whose values live in the value table (the memory backend used here
    ** would otherwise store them on the parent, with no sub-query).
    ***************************************************************************/
   @BeforeEach
   void searchableDocuments() throws Exception
   {
      instance.getTable("document").withSearchFields(new ArrayList<>(List.of("title")));
      RuntimeMetaDataOverlay.refresh(instance);
      admin();
      CollaborationRecords.insert(CollaborationTables.FIELD_DEFINITION, new QRecord().withValue("tableName", "document").withValue("name", "note")
         .withValue("label", "Note").withValue("type", "STRING").withValue("status", "ACTIVE").withValue("maxLength", 30).withValue("searchable", true));
      CollaborationRecords.insert(CollaborationTables.FIELD_VALUE, new QRecord().withValue("tableName", "document").withValue("recordId", "2")
         .withValue("fieldName", "note").withValue("valueText", "Quarterly").withValue("parentDeleted", false));
      login("alice");
      var tag = new TagsService().create("document", "Urgent", null);
      new TagsService().apply("document", 1, List.of(tag.id()), List.of());
      tagId = tag.id();
      instance.getTable("document").withVirtualField(new QVirtualFieldMetaData("cf_note", QFieldType.STRING).withLabel("Note").withIsEditable(false)
         .withIsQueryCriteria(true).withIsQuerySelectable(true).withValueProvider(new QCodeReference(CustomFieldValueProvider.class))
         .withCriteriaExpander(new QCodeReference(FieldCriteriaExpander.class)));
      instance.getTable("document").getSearchFields().add("cf_note");
      assertThat(instance.getTable("document").getSearchFields()).contains("title", "collaborationTags", "cf_note");
      assertThat(instance.getTable("document").getVirtualFields()).containsKeys("collaborationTags", "cf_note");
   }



   /***************************************************************************
    ** With the default rules every reader of the table searches by tag and by
    ** custom field, as before.
    ***************************************************************************/
   @Test
   void defaultRulesSearchTagsAndCustomFields() throws Exception
   {
      assertThat(search("First")).containsExactly(1);
      assertThat(search("Urgent")).containsExactly(1);
      assertThat(search("#urgent")).containsExactly(1);
      assertThat(search("Quarterly")).containsExactly(2);
      assertThat(tagFilter()).containsExactly(1);
      assertThat(noteFilter()).containsExactly(2);
   }



   /***************************************************************************
    ** A host that requires a permission on the link tables: a reader without it
    ** still searches the fields of the table itself; tag and custom field terms
    ** match nothing; explicit criteria on those fields stay refused; nothing
    ** changes for a reader who holds the permission.
    ***************************************************************************/
   @Test
   void protectedTablesContributeNothingInsteadOfRefusingTheSearch() throws Exception
   {
      protect(instance, CollaborationTables.RECORD_TAG, CollaborationTables.TAG, CollaborationTables.FIELD_VALUE);
      assertThat(search("First")).containsExactly(1);
      assertThat(search("document")).containsExactly(1, 2);
      assertThat(search("Urgent")).isEmpty();
      assertThat(search("#urgent")).isEmpty();
      assertThat(search("Quarterly")).isEmpty();
      assertThatThrownBy(this::tagFilter).isInstanceOf(QPermissionDeniedException.class);
      assertThatThrownBy(this::noteFilter).isInstanceOf(QPermissionDeniedException.class);

      login("alice", CollaborationPermissions.VIEW);
      assertThat(search("First")).containsExactly(1);
      assertThat(search("Urgent")).containsExactly(1);
      assertThat(search("#urgent")).containsExactly(1);
      assertThat(search("Quarterly")).containsExactly(2);
      assertThat(tagFilter()).containsExactly(1);
      assertThat(noteFilter()).containsExactly(2);
   }



   /***************************************************************************
    ** Either tag table being refused is enough: both are sub-query tables.
    ***************************************************************************/
   @Test
   void eitherProtectedTagTableContributesNothing() throws Exception
   {
      var defaultTagRules = instance.getTable(CollaborationTables.TAG).getPermissionRules();
      protect(instance, CollaborationTables.TAG);
      assertThat(search("First")).containsExactly(1);
      assertThat(search("#urgent")).isEmpty();
      assertThat(search("Quarterly")).containsExactly(2);
      instance.getTable(CollaborationTables.TAG).withPermissionRules(defaultTagRules);
      assertThat(search("#urgent")).containsExactly(1);
      protect(instance, CollaborationTables.RECORD_TAG);
      assertThat(search("First")).containsExactly(1);
      assertThat(search("Urgent")).isEmpty();
      assertThat(search("Quarterly")).containsExactly(2);
   }



   /***************************************************************************
    ** What a host does when it puts its own permission on these tables: the
    ** permission is required first, then the table keeps its own checker.
    ***************************************************************************/
   static void protect(QInstance instance, String... tableNames)
   {
      for(String tableName : tableNames)
      {
         var rules = instance.getTable(tableName).getPermissionRules();
         HostPermission.DELEGATES.put(tableName, rules.getCustomPermissionChecker());
         instance.getTable(tableName).withPermissionRules(rules.clone().withCustomPermissionChecker(new QCodeReference(HostPermission.class)));
      }
   }



   /***************************************************************************
    ** A host permission in front of a table's own checker.
    ***************************************************************************/
   public static class HostPermission implements CustomPermissionChecker
   {
      private static final Map<String, QCodeReference> DELEGATES = new ConcurrentHashMap<>();



      /************************************************************************
       ** Refuse a session without the permission; otherwise ask the table.
       ************************************************************************/
      @Override
      public void checkPermissionsThrowing(AbstractActionInput input, MetaDataWithPermissionRules metadata) throws QPermissionDeniedException
      {
         if(!QContext.getQSession().hasPermission(CollaborationPermissions.VIEW))
         {
            throw (new QPermissionDeniedException("This needs the " + CollaborationPermissions.VIEW + " permission."));
         }
         QCodeLoader.getAdHoc(CustomPermissionChecker.class, DELEGATES.get(metadata.getName())).checkPermissionsThrowing(input, metadata);
      }
   }



   /***************************************************************************
    ** Global record search as a signed-in person, limited to the host table.
    ***************************************************************************/
   private List<Integer> search(String term) throws QException
   {
      return (new RecordSearchAction().execute(new RecordSearchInput().withTableNames(List.of("document")).withSearchTerm(term).withInputSource(QInputSource.USER))
         .getResults().stream().map(result -> ValueUtils.getValueAsInteger(result.getRecordId())).sorted().toList());
   }



   /***************************************************************************
    ** An explicit Tags criterion on a record list.
    ***************************************************************************/
   private List<Integer> tagFilter() throws QException
   {
      return (ids(new QQueryFilter().withCriteria("collaborationTags", QCriteriaOperator.EQUALS, tagId)));
   }



   /***************************************************************************
    ** An explicit custom field criterion on a record list.
    ***************************************************************************/
   private List<Integer> noteFilter() throws QException
   {
      return (ids(new QQueryFilter().withCriteria("cf_note", QCriteriaOperator.EQUALS, "Quarterly")));
   }



   /***************************************************************************
    ** Matching document ids through the real query action.
    ***************************************************************************/
   private List<Integer> ids(QQueryFilter filter) throws QException
   {
      QueryInput input = new QueryInput("document").withFilter(filter);
      input.setInputSource(QInputSource.USER);
      return (new QueryAction().execute(input).getRecords().stream().map(row -> row.getValueInteger("id")).sorted().toList());
   }
}
