<%--
  ~ Copyright 2022 SimIS Inc.
  ~
  ~ Licensed under the Apache License, Version 2.0 (the "License");
  ~ you may not use this file except in compliance with the License.
  ~ You may obtain a copy of the License at
  ~
  ~     http://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing, software
  ~ distributed under the License is distributed on an "AS IS" BASIS,
  ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  ~ See the License for the specific language governing permissions and
  ~ limitations under the License.
  --%>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<%@ taglib prefix="geoip" uri="/WEB-INF/tlds/geoip-functions.tld" %>
<%@ taglib prefix="date" uri="/WEB-INF/tlds/date-functions.tld" %>
<%@ taglib prefix="text" uri="/WEB-INF/tlds/text-functions.tld" %>
<jsp:useBean id="userSession" class="com.simisinc.platform.presentation.controller.UserSession" scope="session"/>
<jsp:useBean id="widgetContext" class="com.simisinc.platform.presentation.controller.WidgetContext" scope="request"/>
<jsp:useBean id="formDataList" class="java.util.ArrayList" scope="request"/>
<jsp:useBean id="recordPaging" class="com.simisinc.platform.infrastructure.database.DataConstraints" scope="request"/>
<script nonce="${cspNonce}">
  function markFormAsProcessed(dataId) {
    if (!confirm("Mark as processed?")) {
      return;
    }
    postAction('${widgetContext.uri}?action=markAsProcessed&widget=${widgetContext.uniqueId}&token=${userSession.formToken}&dataId=' + dataId);
  }
  function claimForm(dataId) {
    if (!confirm("Add this record to your list?")) {
      return;
    }
    postAction('${widgetContext.uri}?action=claim&widget=${widgetContext.uniqueId}&token=${userSession.formToken}&dataId=' + dataId);
  }
  function archiveForm(dataId) {
    if (!confirm("Are you sure you want to archive this record and hide it?")) {
      return;
    }
    postAction('${widgetContext.uri}?action=archive&widget=${widgetContext.uniqueId}&token=${userSession.formToken}&dataId=' + dataId);
  }
  // Apply the Status and Spam filters the moment they change. Until this, picking "Processed" did
  // nothing until Filter was also clicked, and nothing on the page said the list below no longer
  // matched the controls -- so the Awaiting list sat under a dropdown reading "Processed" and read
  // as a broken filter. The date and form fields still wait for Filter on purpose: a date range
  // needs both ends set before it means anything, and submitting after the first would reload the
  // page mid-entry. Delegated from document because this script runs before the form exists, and
  // guarded so a second instance of the widget on one page doesn't bind twice.
  if (!window.formDataFilterAutosubmitBound) {
    window.formDataFilterAutosubmitBound = true;
    document.addEventListener('change', function (event) {
      var el = event.target;
      if (el && el.matches && el.matches('select[data-filter-autosubmit]') && el.form) {
        el.form.submit();
      }
    });
  }
</script>
<c:if test="${!empty title}">
  <h2 class="widget-title"><c:if test="${!empty icon}"><i class="fa ${fn:escapeXml(icon)}"></i> </c:if><c:out value="${title}"/></h2>
</c:if>
<%@include file="../page_messages.jspf" %>
<c:choose>
  <c:when test="${singleSubmissionView}">
    <%-- issue #1162 -- arrived via a "Review this submission" link from the notification email;
         show just that one record instead of the normal filter form, which would otherwise imply a
         filter is active that isn't --%>
    <div class="callout radius primary margin-bottom-10">
      <p class="u-mb-0">
        <i class="fa fa-link"></i> Showing the one submission linked from your notification email, regardless of its current status.
        <a href="${widgetContext.uri}">View all submissions</a>
      </p>
    </div>
  </c:when>
  <c:otherwise>
    <%-- Filters (GET so the criteria live in the URL and paging preserves them) --%>
    <form method="get" autocomplete="off" class="margin-bottom-10">
      <div class="grid-x grid-margin-x">
        <div class="cell medium-3">
          <label>Form
            <input type="text" name="formUniqueId" placeholder="e.g. contact-us" value="<c:out value='${formUniqueId}'/>">
          </label>
        </div>
        <div class="cell medium-3">
          <label>Status
            <select name="status" data-filter-autosubmit>
              <option value="awaiting"<c:if test="${status eq 'awaiting'}"> selected</c:if>>Awaiting review</option>
              <option value="claimed"<c:if test="${status eq 'claimed'}"> selected</c:if>>Claimed</option>
              <option value="processed"<c:if test="${status eq 'processed'}"> selected</c:if>>Processed</option>
              <option value="dismissed"<c:if test="${status eq 'dismissed'}"> selected</c:if>>Dismissed</option>
            </select>
          </label>
        </div>
        <div class="cell medium-3">
          <label>Spam
            <select name="spam" data-filter-autosubmit>
              <option value=""<c:if test="${empty spam}"> selected</c:if>>All</option>
              <option value="flagged"<c:if test="${spam eq 'flagged'}"> selected</c:if>>Spam-Flagged Only</option>
              <option value="excluded"<c:if test="${spam eq 'excluded'}"> selected</c:if>>Exclude Spam-Flagged</option>
            </select>
          </label>
        </div>
        <div class="cell medium-3">
          <label>From date
            <input type="date" name="fromDate" value="<c:out value='${fromDate}'/>">
          </label>
        </div>
        <div class="cell medium-3">
          <label>To date
            <input type="date" name="toDate" value="<c:out value='${toDate}'/>">
          </label>
        </div>
        <div class="cell medium-12">
          <button type="submit" class="button small primary radius"><i class="fa fa-filter"></i> Filter</button>
          <a href="${widgetContext.uri}" class="button small secondary radius">Clear</a>
        </div>
      </div>
    </form>
  </c:otherwise>
</c:choose>
<c:if test="${!empty formDataList}">
  <p><small>Forms found: <fmt:formatNumber value="${recordPaging.totalRecordCount}" /></small></p>
</c:if>
<form method="post" action="${widgetContext.uri}">
  <%-- Required by controller --%>
  <input type="hidden" name="widget" value="${widgetContext.uniqueId}"/>
  <input type="hidden" name="token" value="${userSession.formToken}"/>
  <%-- Form --%>
  <input type="hidden" name="command" value="downloadCSVFile"/>
  <%-- Carry the currently active filters through so the export matches what's on screen (this is a
       separate <form> from the GET filter form above, so it wouldn't otherwise see them) --%>
  <input type="hidden" name="formUniqueId" value="<c:out value='${formUniqueId}'/>"/>
  <input type="hidden" name="status" value="<c:out value='${status}'/>"/>
  <input type="hidden" name="spam" value="<c:out value='${spam}'/>"/>
  <input type="hidden" name="fromDate" value="<c:out value='${fromDate}'/>"/>
  <input type="hidden" name="toDate" value="<c:out value='${toDate}'/>"/>
  <input type="hidden" name="formDataId" value="<c:out value='${param.formDataId}'/>"/>
  <button type="submit" class="button small secondary radius"><i class="fa fa-download"></i> Download CSV</button>
</form>
<table>
  <thead>
  <tr>
    <th colspan="2">Form Values</th>
    <th>IP Address</th>
    <th>Form</th>
    <th>Action</th>
  </tr>
  </thead>
  <tbody>
  <c:if test="${empty formDataList}">
    <tr>
      <td colspan="5">
        No form records were found
      </td>
    </tr>
  </c:if>
  <c:forEach items="${formDataList}" var="formData">
    <tr>
      <td>
        <div class="grid-x grid-padding-x">
          <div class="small-4 text-right cell">
            <small>Submitted</small>
          </div>
          <div class="small-8 cell">
            <small>
              <c:out value="${date:relative(formData.created)}" /> &bull;
              <fmt:formatDate pattern="EEE" value="${formData.created}"/>
              <fmt:formatDate pattern="M/d/yyyy" value="${formData.created}"/>
              <fmt:formatDate pattern="hh:mm a" value="${formData.created}"/>
            </small>
            <c:if test="${formData.flaggedAsSpam}"><span class="alert label">spam likely</span></c:if>
            <%-- Review state on the row itself. Without it the Processed and Dismissed views looked
                 exactly like Awaiting review -- nothing on a row said what had happened to it -- and
                 the single-submission view (reached from the notification email, "regardless of its
                 current status") gave no hint of that status at all. Independent labels rather than
                 one precedence-picked word, because the states are independent facts: a record can
                 be processed and later dismissed, and both happened. --%>
            <c:if test="${!empty formData.processed}"><span class="success label">Processed</span></c:if>
            <c:if test="${!empty formData.dismissed}"><span class="secondary label">Dismissed</span></c:if>
            <c:if test="${!empty formData.claimed && empty formData.processed && empty formData.dismissed}"><span class="primary label">Claimed</span></c:if>
            <c:if test="${empty formData.claimed && empty formData.processed && empty formData.dismissed}"><span class="warning label">Awaiting review</span></c:if>
          </div>
        </div>
        <div class="grid-x grid-padding-x">
          <div class="small-4 text-right cell">
            <small>GeoIP Location</small>
          </div>
          <div class="small-8 cell">
            <small><c:out value="${geoip:location(formData.ipAddress, '--')}"/></small>
          </div>
        </div>
        <c:forEach items="${formData.formFieldList}" var="formField" varStatus="formFieldStatus">
          <c:if test="${!empty formField.userValue}">
            <div class="grid-x grid-padding-x">
              <div class="small-4 text-right cell">
                <small><c:out value="${formField.label}"/></small>
              </div>
              <div class="small-8 cell">
                <c:choose>
                  <c:when test="${formField.type eq 'email'}"><a href="mailto:<c:out value="${formField.userValue}"/>"><c:out value="${text:trim(formField.userValue, 512, true)}"/></a></c:when>
                  <c:when test="${formField.type eq 'file'}">
                    <%-- A file the visitor attached (issue #2130). The value is the upload's id, and
                         formUploads only holds this submission's own uploads, so a value can never show
                         another submission's file. The preview is the re-encoded thumbnail, never the
                         file itself, and both it and the download are refused unless the scan passed,
                         or the image was stored without one because the site doesn't require it. --%>
                    <c:set var="formUpload" value="${formUploads[formData.id][formField.userValue]}"/>
                    <c:choose>
                      <c:when test="${empty formUpload}">
                        <small>The attached file is no longer available.</small>
                      </c:when>
                      <c:otherwise>
                        <c:if test="${!empty formUpload.thumbnailUrl}">
                          <a href="${ctx}<c:out value="${formUpload.downloadUrl}"/>"><img src="${ctx}<c:out value="${formUpload.thumbnailUrl}"/>" width="160" alt="Preview of <c:out value="${formUpload.filename}"/>" loading="lazy" /></a><br />
                        </c:if>
                        <c:out value="${formUpload.filename}"/><br />
                        <small>
                          <c:out value="${formUpload.type}"/> &bull; <c:out value="${formUpload.size}"/><c:if test="${!empty formUpload.dimensions}"> &bull; <c:out value="${formUpload.dimensions}"/></c:if>
                        </small><br />
                        <c:choose>
                          <%-- The label and the button share one centered row. Side by side as plain inline
                               elements they sat at different heights: a button carries a bottom margin
                               and is middle-aligned, a label has neither. --%>
                          <c:when test="${formUpload.clean}">
                            <div class="u-d-flex align-middle u-mt-4 u-mb-4">
                              <span class="success label u-mr-5">Scanned clean</span>
                              <a class="button tiny secondary radius u-mb-0" href="${ctx}<c:out value="${formUpload.downloadUrl}"/>"><i class="fa fa-download"></i> Download</a>
                            </div>
                          </c:when>
                          <c:when test="${formUpload.scanNotRequired}">
                            <div class="u-d-flex align-middle u-mt-4 u-mb-4">
                              <span class="secondary label u-mr-5">Not scanned</span>
                              <a class="button tiny secondary radius u-mb-0" href="${ctx}<c:out value="${formUpload.downloadUrl}"/>"><i class="fa fa-download"></i> Download</a>
                            </div>
                            <small>Rebuilt from its pixels. A malware scan isn't required for images on this site.</small>
                          </c:when>
                          <c:otherwise>
                            <span class="alert label">Not scanned clean</span> <small>This file can't be downloaded.</small>
                          </c:otherwise>
                        </c:choose>
                      </c:otherwise>
                    </c:choose>
                  </c:when>
                  <c:otherwise><c:out value="${formField.userValue}"/></c:otherwise>
                </c:choose>
              </div>
            </div>
          </c:if>
        </c:forEach>
        <c:if test="${!empty formData.queryParameters}">
          <div class="grid-x grid-padding-x">
            <div class="small-4 text-right cell">
              <small>Data</small>
            </div>
            <div class="small-8 cell">
              <small>
                <c:out value="${formData.queryParameters}" />
              </small>
            </div>
          </div>
        </c:if>
        <c:if test="${!empty formData.url}">
          <div class="grid-x grid-padding-x">
            <div class="small-4 text-right cell">
              <small>Url</small>
            </div>
            <div class="small-8 cell">
              <small>
                <c:out value="${formData.url}" />
              </small>
            </div>
          </div>
        </c:if>
      </td>
      <td valign="top">
        <c:choose>
          <c:when test="${!empty formData.claimed}">
            <span id="${formData.id}" class="success round label"><i class="fa fa-check-square-o"></i></span>
          </c:when>
          <c:otherwise>
            &nbsp;
            <%--<span id="${formData.id}" class="secondary round label"><i class="fa fa-square-o"></i></span>--%>
          </c:otherwise>
        </c:choose>
      </td>
      <td nowrap valign="top"><c:out value="${formData.ipAddress}"/></td>
      <td nowrap valign="top"><c:out value="${formData.formUniqueId}"/></td>
      <td nowrap valign="top">
        <%-- Each action shows only while it can still change the record, which is exactly the guard
             FormDataRepository applies. Before, all three rendered on every row whatever its state:
             Claim and Mark as Processed were then silent no-ops (tryToMarkAsClaimed and
             markAsProcessed both require the column to be NULL) that each logged a FAILURE audit
             event, and Remove was worse -- markAsArchived has no guard, so re-archiving a dismissed
             record overwrote dismissed/dismissed_by and rewrote who had dismissed it and when. --%>
        <c:if test="${empty formData.claimed}">
          <a class="button radius small primary" href="#" data-js-call="claimForm" data-js-arg1="${formData.id}">Claim</a>
        </c:if>
        <c:if test="${empty formData.processed}">
          <a class="button radius small primary" href="#" data-js-call="markFormAsProcessed" data-js-arg1="${formData.id}">Mark as Processed</a>
        </c:if>
        <c:if test="${empty formData.dismissed}">
          <a class="button radius small alert" href="#" data-js-call="archiveForm" data-js-arg1="${formData.id}">Remove</a>
        </c:if>
      </td>
    </tr>
  </c:forEach>
  </tbody>
</table>
<%-- Paging Control --%>
<%@include file="../paging_control.jspf" %>
