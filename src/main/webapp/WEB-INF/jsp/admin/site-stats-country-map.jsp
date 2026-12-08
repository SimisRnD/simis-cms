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
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<jsp:useBean id="userSession" class="com.simisinc.platform.presentation.controller.UserSession" scope="session"/>
<jsp:useBean id="widgetContext" class="com.simisinc.platform.presentation.controller.WidgetContext" scope="request"/>
<jsp:useBean id="mapCredentials" class="com.simisinc.platform.domain.model.maps.MapCredentials" scope="request"/>
<jsp:useBean id="locationStatsList" class="java.util.ArrayList" scope="request"/>
<jsp:useBean id="locationStatsJson" class="java.lang.String" scope="request"/>
<jsp:useBean id="optionsList" class="java.util.LinkedHashMap" scope="request"/>
<jsp:useBean id="currentValue" class="java.lang.String" scope="request"/>
<%-- Visits by country: one circle per country, sized by its visits. Each circle sits on a fixed
     point for the country, taken from a lookup table (CountryCoordinatesCommand). No visitor's
     coordinates are read, so the map works for visitors who are not signed in. --%>
<link rel="stylesheet" href="${ctx}/javascript/leaflet-1.9.4/leaflet.css" />
<script src="${ctx}/javascript/leaflet-1.9.4/leaflet.js"></script>
<c:if test="${!empty title}">
  <h2 class="widget-title"><c:if test="${!empty icon}"><i class="fa ${fn:escapeXml(icon)}"></i> </c:if><c:out value="${title}" /></h2>
</c:if>
<c:if test="${!empty optionsList}">
  <ul class="tabs" id="tabs${widgetContext.uniqueId}">
    <c:forEach items="${optionsList}" var="option" varStatus="status">
      <li id="val<c:out value="${option.value}"/>-${widgetContext.uniqueId}" class="tabs-title<c:if test="${(empty currentValue and status.first) or option.value eq currentValue}"> is-active</c:if>"><a href="#" class="js-updateStats${widgetContext.uniqueId}" data-value="<c:out value="${option.value}"/>"><c:out value="${option.key}"/></a></li>
    </c:forEach>
  </ul>
</c:if>
<%-- role="figure" and a label name the map for assistive technology without hiding Leaflet's own
     keyboard-operable controls (Section 508 / WCAG 1.1.1). The circles themselves cannot be reached
     from the keyboard, so the label points to the table that carries the same figures as text.
     The starting data travels in a data attribute, HTML-escaped, rather than being written into
     the script. --%>
<div id="mapid${widgetContext.uniqueId}" class="u-h-320" role="figure"
     aria-label="Map of visits by country, ${fn:length(locationStatsList)} countries plotted. The Top Countries table lists the same figures."
     data-points="<c:out value="${locationStatsJson}" />"></div>
<p id="mapEmpty${widgetContext.uniqueId}"<c:if test="${!empty locationStatsList}"> hidden</c:if>>No visits with a known country were found</p>
<p><small>Each circle sits on a main city of its country and is sized by that country's visits. It is not where any visitor was. Bots are not counted.</small></p>
<script nonce="${cspNonce}">
  // Inside one function so that nothing here becomes a page global; see the range tabs note in
  // site-stats-location-stats-table.jsp
  (function () {
    var mapElement = document.getElementById("mapid${widgetContext.uniqueId}");
    var emptyNote = document.getElementById("mapEmpty${widgetContext.uniqueId}");
    var map = L.map(mapElement, {
      center: L.latLng(20, 0),
      zoom: 2,
      // Keep the page scrolling when the pointer crosses the map; the zoom buttons still work
      scrollWheelZoom: false
    });
    <c:choose>
    <c:when test="${mapCredentials.service eq 'custom'}">
    L.tileLayer('${mapCredentials.tileServerUrl}', {
      attribution: 'Map data &copy; <a href="https://openstreetmap.org">OpenStreetMap</a> contributors',
      minZoom: 1,
      maxZoom: 10
    }).addTo(map);
    </c:when>
    <c:otherwise>
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
      attribution: 'Map data &copy; <a href="https://openstreetmap.org">OpenStreetMap</a> contributors',
      minZoom: 1,
      maxZoom: 10
    }).addTo(map);
    </c:otherwise>
    </c:choose>

    var circles = L.layerGroup().addTo(map);

    // A text node, never markup: a country name is data
    function describe(item) {
      var span = document.createElement("span");
      span.textContent = item.label + ": " + Number(item.sessionCount).toLocaleString() +
          (Number(item.sessionCount) === 1 ? " visit (" : " visits (") + Number(item.percentage).toFixed(1) + "%)";
      return span;
    }

    function draw(data) {
      circles.clearLayers();
      var points = (data || []).filter(function (item) {
        return item.mapped;
      });
      var most = points.reduce(function (max, item) {
        return Math.max(max, Number(item.sessionCount));
      }, 0);
      // Largest first, so a small country's circle is drawn over a large neighbor's and stays
      // reachable with the pointer
      points.sort(function (a, b) {
        return Number(b.sessionCount) - Number(a.sessionCount);
      });
      points.forEach(function (item) {
        // Area, not radius, follows the visit count: a country with four times the visits gets a
        // circle with four times the area
        var radius = 4 + 24 * Math.sqrt(Number(item.sessionCount) / most);
        var circle = L.circleMarker([item.latitude, item.longitude], {
          radius: radius,
          color: "#1f4e8c",
          weight: 1,
          fillColor: "#2f6fbf",
          fillOpacity: 0.45
        });
        circle.bindTooltip(describe(item));
        circle.bindPopup(describe(item));
        circles.addLayer(circle);
      });
      mapElement.setAttribute("aria-label", "Map of visits by country, " + points.length +
          " countries plotted. The Top Countries table lists the same figures.");
      emptyNote.hidden = points.length > 0;
    }

    var initial = [];
    try {
      initial = JSON.parse(mapElement.dataset.points || "[]");
    } catch (e) {
      initial = [];
    }
    draw(initial);

    <c:if test="${!empty optionsList}">
    var tabs = document.getElementById("tabs${widgetContext.uniqueId}");

    function select(value) {
      tabs.querySelectorAll("li").forEach(function (li) {
        li.classList.toggle("is-active", li.id === "val" + value + "-${widgetContext.uniqueId}");
      });
      $.ajax({
        url: '${widgetContext.uri}?widget=${widgetContext.uniqueId}&action=get&value=' + encodeURIComponent(value) + '&token=${userSession.formToken}',
        type: 'GET',
        dataType: 'json',
        cache: false,
        timeout: 5000
      }).done(draw);
    }

    document.querySelectorAll(".js-updateStats${widgetContext.uniqueId}").forEach(function (el) {
      el.addEventListener("click", function (event) {
        event.preventDefault();
        select(el.dataset.value);
      });
    });
    </c:if>
  })();
</script>
