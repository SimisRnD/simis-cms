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
package com.simisinc.platform.application.cms;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.simisinc.platform.domain.model.BotUserAgent;
import com.simisinc.platform.infrastructure.persistence.BotUserAgentRepository;

/**
 * A removal has to be remembered, or the next release's shipped signature file adds the entry
 * straight back (see UpdateBotUserAgentListCommand).
 */
class DeleteBotUserAgentListCommandTest {

  @Test
  void aSuccessfulDeleteIsRememberedAsARemoval() {
    BotUserAgent record = new BotUserAgent();
    record.setId(7L);
    record.setUserAgent("python-requests");

    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(() -> BotUserAgentRepository.remove(record)).thenReturn(true);

      Assertions.assertTrue(DeleteBotUserAgentListCommand.delete(record));

      repository.verify(() -> BotUserAgentRepository.markRemoved("python-requests"));
      cache.verify(() -> LoadBotUserAgentListCommand.removeFromCache(record));
    }
  }

  @Test
  void aFailedDeleteIsNotRememberedAsARemoval() {
    // The row is still in the table, so nothing was removed and there is nothing to keep out
    BotUserAgent record = new BotUserAgent();
    record.setId(7L);
    record.setUserAgent("python-requests");

    try (MockedStatic<BotUserAgentRepository> repository = mockStatic(BotUserAgentRepository.class);
        MockedStatic<LoadBotUserAgentListCommand> cache = mockStatic(LoadBotUserAgentListCommand.class)) {
      repository.when(() -> BotUserAgentRepository.remove(record)).thenReturn(false);

      Assertions.assertFalse(DeleteBotUserAgentListCommand.delete(record));

      repository.verify(() -> BotUserAgentRepository.markRemoved(anyString()), never());
    }
  }
}
