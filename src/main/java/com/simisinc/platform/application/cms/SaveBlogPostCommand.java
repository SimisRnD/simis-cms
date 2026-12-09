/*
 * Copyright 2022 SimIS Inc. (https://www.simiscms.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.simisinc.platform.application.cms;

import com.simisinc.platform.application.DataException;
import com.simisinc.platform.application.FieldLengthCommand;
import com.simisinc.platform.application.cms.UrlCommand;
import com.simisinc.platform.domain.events.cms.BlogPostPublishedEvent;
import com.simisinc.platform.domain.model.cms.BlogPost;
import com.simisinc.platform.infrastructure.indexnow.IndexNowNotifier;
import com.simisinc.platform.infrastructure.persistence.cms.BlogPostRepository;
import com.simisinc.platform.infrastructure.workflow.WorkflowManager;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import static com.simisinc.platform.application.cms.GenerateBlogPostUniqueIdCommand.generateUniqueId;

/**
 * Validates and saves blog post objects
 *
 * @author matt rajkowski
 * @created 8/7/18 3:36 PM
 */
public class SaveBlogPostCommand {

  public static final String allowedChars = "abcdefghijklmnopqrstuvwxyz";
  private static Log LOG = LogFactory.getLog(SaveBlogPostCommand.class);

  // The fields an admin types or pastes on the blog editor (issue #1740). The sweep that guarded
  // the other editors missed this one, so a keyword list over 255 characters reached Postgres and
  // came back as "could not be saved due to a system error" with nothing naming the field.
  // @column blog_posts.title
  private static final int MAX_TITLE_LENGTH = 255;
  // @column blog_posts.keywords
  private static final int MAX_KEYWORDS_LENGTH = 255;
  // @column blog_posts.source_url
  private static final int MAX_SOURCE_URL_LENGTH = 512;
  // @column blog_posts.image_url
  private static final int MAX_IMAGE_URL_LENGTH = 255;
  // @column blog_posts.share_image_url
  private static final int MAX_SHARE_IMAGE_URL_LENGTH = 255;

  public static BlogPost saveBlogPost(BlogPost blogPostBean) throws DataException {

    // Required dependencies
    if (blogPostBean.getCreatedBy() == -1) {
      throw new DataException("The user saving this blog post was not set");
    }
    if (blogPostBean.getBlogId() == -1) {
      throw new DataException("A blog must be set");
    }

    // Validate the fields
    StringBuilder errorMessages = new StringBuilder();
    if (StringUtils.isBlank(blogPostBean.getTitle())) {
      errorMessages.append("A title is required");
    } else {
      FieldLengthCommand.appendIfTooLong(errorMessages, "; ", "A title",
          blogPostBean.getTitle(), MAX_TITLE_LENGTH);
    }
    FieldLengthCommand.appendIfTooLong(errorMessages, "; ", "Keywords",
        blogPostBean.getKeywords(), MAX_KEYWORDS_LENGTH);
    FieldLengthCommand.appendIfTooLong(errorMessages, "; ", "A banner image URL",
        blogPostBean.getImageUrl(), MAX_IMAGE_URL_LENGTH);
    FieldLengthCommand.appendIfTooLong(errorMessages, "; ", "A share image URL",
        blogPostBean.getShareImageUrl(), MAX_SHARE_IMAGE_URL_LENGTH);
    if (StringUtils.isBlank(blogPostBean.getBody())) {
      if (errorMessages.length() > 0) {
        errorMessages.append("; ");
      }
      errorMessages.append("A body is required");
    }
    if (blogPostBean.getStartDate() != null && blogPostBean.getEndDate() != null && blogPostBean.getEndDate().before(blogPostBean.getStartDate())) {
      if (errorMessages.length() > 0) {
        errorMessages.append("; ");
      }
      errorMessages.append("The end date needs to come after the start date");
    }
    // #1420: source_url is rendered into an href, so constrain it at the source. isUrlValid
    // accepts http/https only, which rules out javascript: and data: before the value is stored.
    if (StringUtils.isNotBlank(blogPostBean.getSourceUrl())
        && !UrlCommand.isUrlValid(blogPostBean.getSourceUrl().trim())) {
      if (errorMessages.length() > 0) {
        errorMessages.append("; ");
      }
      errorMessages.append("The source article link must be a full http:// or https:// address");
    } else {
      // a link that is not a URL at all is reported as that, not also as too long
      FieldLengthCommand.appendIfTooLong(errorMessages, "; ", "The source article link",
          blogPostBean.getSourceUrl(), MAX_SOURCE_URL_LENGTH);
    }
    if (errorMessages.length() > 0) {
      throw new DataException("Please check the form and try again:\n" + errorMessages.toString());
    }

    // Clean the content
    String cleanedContent = HtmlCommand.cleanContent(blogPostBean.getBody());

    // Transform the fields and store...
    BlogPost blogPost;
    if (blogPostBean.getId() > -1) {
      LOG.debug("Saving an existing record... ");
      blogPost = BlogPostRepository.findById(blogPostBean.getId());
      if (blogPost == null) {
        throw new DataException("The existing record could not be found");
      }
      // createdBy is set once, below, only for a genuinely new record -- an edit must not
      // reassign the original creator to whoever happens to be editing it today
    } else {
      LOG.debug("Saving a new record... ");
      blogPost = new BlogPost();
      blogPost.setCreatedBy(blogPostBean.getCreatedBy());
    }

    // Check for events
    boolean justPublished = false;
    if (blogPost.getId() > -1) {
      // If it's existing, and just now being published (from draft)
      if (blogPost.getPublished() == null && blogPostBean.getPublished() != null) {
        justPublished = true;
      }
    } else {
      // If it's new and being published (not draft)
      if (blogPostBean.getPublished() != null) {
        justPublished = true;
      }
    }

    // @note set the uniqueId before setting the name
    blogPost.setUniqueId(generateUniqueId(blogPost, blogPostBean));
    blogPost.setBlogId(blogPostBean.getBlogId());
    blogPost.setTitle(blogPostBean.getTitle());
    blogPost.setBody(cleanedContent);
    blogPost.setSummary(blogPostBean.getSummary());
    blogPost.setKeywords(blogPostBean.getKeywords());
    blogPost.setImageUrl(blogPostBean.getImageUrl());
    // #1974. Copied here for the reason the comment below spells out: a field that reaches the bean
    // but is never copied onto the record being saved is discarded in silence, which is exactly how
    // sourceUrl and excludeFromFeed stayed inert until #1957. Covered by a save/read-back test.
    blogPost.setShareImageUrl(blogPostBean.getShareImageUrl());
    blogPost.setModifiedBy(blogPostBean.getModifiedBy());
    blogPost.setPublished(blogPostBean.getPublished());
    blogPost.setStartDate(blogPostBean.getStartDate());
    blogPost.setEndDate(blogPostBean.getEndDate());
    // Governed publish workflow fields (issue #407 phase 2) -- must be copied through so
    // BlogEditorWidget's reset-on-unpublish (and its restore-existing-value mass-assignment guard)
    // actually reaches the persisted record, rather than being silently discarded in favor of
    // whatever this freshly-reloaded blogPost already had.
    blogPost.setDraftStatus(blogPostBean.getDraftStatus());
    blogPost.setSubmittedBy(blogPostBean.getSubmittedBy());
    blogPost.setApprovedBy(blogPostBean.getApprovedBy());
    blogPost.setReleaseReference(blogPostBean.getReleaseReference());
    // Tag assignments (issue #633)
    blogPost.setTagIdList(blogPostBean.getTagIdList());
    // Curated link post and syndication opt-out (#1420 / #1419). Both reach this method on the bean
    // and sourceUrl is even validated above, but neither was copied onto the record being saved, so
    // both were discarded exactly the way the comment above warns about: a new post stored the
    // BlogPost defaults (null / false) and an edit silently kept whatever the freshly-reloaded
    // record already had, which made the editor's two fields inert in both directions.
    blogPost.setSourceUrl(blogPostBean.getSourceUrl());
    blogPost.setExcludeFromFeed(blogPostBean.getExcludeFromFeed());
    if (blogPost.getStartDate() == null && blogPost.getPublished() != null) {
      blogPost.setStartDate(blogPost.getPublished());
    }
    BlogPost result = BlogPostRepository.save(blogPost);
    if (result != null) {
      // Trigger events
      if (justPublished) {
        WorkflowManager.triggerWorkflowForEvent(new BlogPostPublishedEvent(result.getId()));
      }
      // Tell IndexNow search engines about any save of a post (first publish or later edit); the
      // notifier submits it only when a guest can read it. Never throws, never blocks.
      IndexNowNotifier.onBlogPostSaved(result);
    }
    return result;
  }
}
