<%--
  ~ Copyright 2026 SimIS Inc.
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
<jsp:useBean id="userSession" class="com.simisinc.platform.presentation.controller.UserSession" scope="session"/>
<jsp:useBean id="widgetContext" class="com.simisinc.platform.presentation.controller.WidgetContext" scope="request"/>
<jsp:useBean id="locationStatsList" class="java.util.ArrayList" scope="request"/>
<jsp:useBean id="label" class="java.lang.String" scope="request"/>
<jsp:useBean id="note" class="java.lang.String" scope="request"/>
<jsp:useBean id="optionsList" class="java.util.LinkedHashMap" scope="request"/>
<jsp:useBean id="currentValue" class="java.lang.String" scope="request"/>
<%-- Visits by place, ranked: the Top Countries and Top Regions reports. Each row is a place, its
     visits and its share of the total; a closing row adds up whatever fell below the limit. --%>
<c:if test="${!empty title}">
  <h2 class="widget-title"><c:if test="${!empty icon}"><i class="fa ${fn:escapeXml(icon)}"></i> </c:if><c:out value="${title}" /></h2>
</c:if>
<%@include file="../page_messages.jspf" %>
<c:if test="${!empty optionsList}">
  <ul class="tabs" id="tabs${widgetContext.uniqueId}">
    <c:forEach items="${optionsList}" var="option" varStatus="status">
      <li id="val<c:out value="${option.value}"/>-${widgetContext.uniqueId}" class="tabs-title<c:if test="${(empty currentValue and status.first) or option.value eq currentValue}"> is-active</c:if>"><a href="#" class="js-updateStats${widgetContext.uniqueId}" data-value="<c:out value="${option.value}"/>"><c:out value="${option.key}"/></a></li>
    </c:forEach>
  </ul>
</c:if>
<div id="stats${widgetContext.uniqueId}">
<table class="unstriped" id="table${widgetContext.uniqueId}">
  <thead>
    <tr>
      <th scope="col"><c:out value="${label}" /></th>
      <th scope="col" class="text-right">Visits</th>
      <th scope="col" class="text-right">Share</th>
    </tr>
  </thead>
  <tbody>
    <c:forEach items="${locationStatsList}" var="stats">
    <tr>
      <td><c:out value="${stats.label}" /></td>
      <td class="text-right"><fmt:formatNumber value="${stats.sessionCount}" /></td>
      <td class="text-right"><fmt:formatNumber value="${stats.percentage}" minFractionDigits="1" maxFractionDigits="1" />%</td>
    </tr>
    </c:forEach>
    <c:if test="${empty locationStatsList}">
      <tr>
        <td colspan="3">Data was not found</td>
      </tr>
    </c:if>
  </tbody>
</table>
<c:if test="${!empty note}">
  <p><small><c:out value="${note}" /></small></p>
</c:if>
</div>
<c:if test="${!empty optionsList}">
<script nonce="${cspNonce}">
  // Range tabs. Everything is inside one function so that nothing here becomes a page global: an
  // admin page renders several tabbed reports side by side, and each one adds its own copy of this
  // script to the same document.
  (function () {
    var tabs = document.getElementById("tabs${widgetContext.uniqueId}");
    var table = document.getElementById("table${widgetContext.uniqueId}");

    function cell(text, className) {
      var td = document.createElement("td");
      if (className) {
        td.className = className;
      }
      // textContent, never innerHTML: a place name is data, not markup
      td.textContent = text;
      return td;
    }

    function render(data) {
      var tbody = document.createElement("tbody");
      (data || []).forEach(function (item) {
        var tr = document.createElement("tr");
        tr.appendChild(cell(item.label == null ? "" : item.label));
        tr.appendChild(cell(Number(item.sessionCount).toLocaleString(), "text-right"));
        tr.appendChild(cell(Number(item.percentage).toFixed(1) + "%", "text-right"));
        tbody.appendChild(tr);
      });
      if (!tbody.children.length) {
        var tr = document.createElement("tr");
        var td = cell("Data was not found");
        td.colSpan = 3;
        tr.appendChild(td);
        tbody.appendChild(tr);
      }
      table.replaceChild(tbody, table.tBodies[0]);
    }

    function select(value) {
      // The tab ids carry the widget's unique id because the reports beside this one offer the same
      // ranges, so an unsuffixed "val30d" would repeat in the document
      tabs.querySelectorAll("li").forEach(function (li) {
        li.classList.toggle("is-active", li.id === "val" + value + "-${widgetContext.uniqueId}");
      });
      $.ajax({
        url: '${widgetContext.uri}?widget=${widgetContext.uniqueId}&action=get&value=' + encodeURIComponent(value) + '&token=${userSession.formToken}',
        type: 'GET',
        dataType: 'json',
        cache: false,
        timeout: 5000
      }).done(render);
    }

    document.querySelectorAll(".js-updateStats${widgetContext.uniqueId}").forEach(function (el) {
      el.addEventListener("click", function (event) {
        event.preventDefault();
        select(el.dataset.value);
      });
    });
  })();
</script>
</c:if>
