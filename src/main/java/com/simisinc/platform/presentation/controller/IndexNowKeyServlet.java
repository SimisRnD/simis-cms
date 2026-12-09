/*
 * Copyright 2026 SimIS Inc. (https://www.simiscms.com)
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

package com.simisinc.platform.presentation.controller;

import java.io.IOException;

import com.simisinc.platform.infrastructure.indexnow.IndexNowNotifier;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Serves the IndexNow verification key at a fixed root path. IndexNow search engines fetch this
 * file (named in each submission's keyLocation) to confirm the submitter controls the host. It sits
 * at the site root, so it covers every URL on the host.
 *
 * <p>Returns 404 when {@code INDEXNOW_KEY} is not set, so an unconfigured install exposes nothing.
 * The 404 is not cached, so setting the key takes effect on the next request.</p>
 */
@WebServlet(name = "IndexNowKeyServlet", urlPatterns = "/indexnow-key.txt")
public class IndexNowKeyServlet extends HttpServlet {

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    response.setContentType("text/plain;charset=UTF-8");
    String key = IndexNowNotifier.configuredKey();
    if (key == null) {
      response.setHeader("Cache-Control", "no-store");
      response.setStatus(HttpServletResponse.SC_NOT_FOUND);
      return;
    }
    response.setHeader("Cache-Control", "public, max-age=86400");
    response.setStatus(HttpServletResponse.SC_OK);
    response.getWriter().print(key);
  }
}
