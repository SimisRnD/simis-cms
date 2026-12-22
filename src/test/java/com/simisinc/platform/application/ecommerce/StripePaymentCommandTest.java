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

package com.simisinc.platform.application.ecommerce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

import java.math.BigDecimal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.simisinc.platform.application.DataException;
import com.simisinc.platform.application.admin.LoadSitePropertyCommand;
import com.simisinc.platform.domain.model.ecommerce.Cart;
import com.simisinc.platform.domain.model.ecommerce.Order;
import com.simisinc.platform.infrastructure.persistence.ecommerce.CustomerRepository;
import com.simisinc.platform.infrastructure.persistence.ecommerce.OrderRepository;
import com.stripe.exception.CardException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.PaymentMethod;
import com.stripe.net.ApiResource;
import com.stripe.param.PaymentIntentCreateParams;

/**
 * Stripe stopped accepting card tokens (tok_...) on the Charges API, so payments are made with a
 * PaymentMethod and a PaymentIntent. An order is only paid when the PaymentIntent has succeeded.
 */
class StripePaymentCommandTest {

  private MockedStatic<LoadSitePropertyCommand> properties;
  private MockedStatic<EcommerceCommand> ecommerce;
  private MockedStatic<OrderStatusCommand> orderStatus;
  private MockedStatic<CustomerRepository> customers;
  private MockedStatic<OrderRepository> orders;
  private MockedStatic<OrderEmailCommand> emails;
  private MockedStatic<PaymentIntent> paymentIntents;

  @BeforeEach
  void setUp() {
    properties = mockStatic(LoadSitePropertyCommand.class);
    properties.when(() -> LoadSitePropertyCommand.loadByName("ecommerce.paymentProcessor")).thenReturn("Stripe");
    ecommerce = mockStatic(EcommerceCommand.class);
    orderStatus = mockStatic(OrderStatusCommand.class);
    customers = mockStatic(CustomerRepository.class);
    customers.when(() -> CustomerRepository.findById(anyLong())).thenReturn(null);
    orders = mockStatic(OrderRepository.class);
    orders.when(() -> OrderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    emails = mockStatic(OrderEmailCommand.class);
    paymentIntents = mockStatic(PaymentIntent.class);
  }

  @AfterEach
  void tearDown() {
    paymentIntents.close();
    emails.close();
    orders.close();
    customers.close();
    orderStatus.close();
    ecommerce.close();
    properties.close();
  }

  private static Order order(String paymentToken) {
    Order order = new Order();
    order.setUniqueId("ORDER-1");
    order.setTotalAmount(new BigDecimal("11.00"));
    order.setPaymentToken(paymentToken);
    return order;
  }

  private static PaymentIntent intent(String status) {
    return ApiResource.GSON.fromJson("{\"id\":\"pi_1\",\"object\":\"payment_intent\",\"livemode\":false,\"status\":\"" + status
        + "\",\"latest_charge\":{\"id\":\"ch_1\",\"object\":\"charge\",\"payment_method_details\":{\"type\":\"card\","
        + "\"card\":{\"brand\":\"visa\",\"last4\":\"4242\",\"country\":\"US\"}}}}", PaymentIntent.class);
  }

  private void assertNotPaid(Order order) {
    assertFalse(order.getPaid());
    orders.verify(() -> OrderRepository.save(any()), never());
    emails.verify(() -> OrderEmailCommand.sendConfirmationEmail(any()), never());
  }

  @Test
  void aSucceededPaymentIsSavedAsPaid() throws Exception {
    ArgumentCaptor<PaymentIntentCreateParams> params = ArgumentCaptor.forClass(PaymentIntentCreateParams.class);
    paymentIntents.when(() -> PaymentIntent.create(params.capture())).thenReturn(intent("succeeded"));

    Order order = order("pm_1");
    assertTrue(StripePaymentCommand.chargeOrder(order));

    assertTrue(order.getPaid());
    assertFalse(order.getLive());
    assertEquals("ch_1", order.getChargeToken());
    assertEquals("4242", order.getPaymentLast4());
    assertEquals(new BigDecimal("11.00"), order.getTotalPaid());
    assertEquals(1100L, params.getValue().getAmount());
    assertEquals("pm_1", params.getValue().getPaymentMethod());
    assertTrue(params.getValue().getConfirm());
    assertTrue(params.getValue().getErrorOnRequiresAction());
    emails.verify(() -> OrderEmailCommand.sendConfirmationEmail(order));
  }

  @Test
  void aPaymentWhichHasNotSucceededIsNotPaid() {
    for (String status : new String[] {"processing", "requires_action", "requires_payment_method", "requires_capture"}) {
      paymentIntents.when(() -> PaymentIntent.create(any(PaymentIntentCreateParams.class))).thenReturn(intent(status));
      Order order = order("pm_1");
      assertThrows(DataException.class, () -> StripePaymentCommand.chargeOrder(order), status);
      assertNotPaid(order);
    }
  }

  @Test
  void aDeclinedCardTellsTheCustomer() {
    assertEquals("The card was declined", messageFor("card_declined"));
  }

  @Test
  void aCardWhichNeedsAuthenticationAsksForADifferentCard() {
    assertTrue(messageFor("authentication_required").contains("use a different card"));
  }

  private String messageFor(String code) {
    paymentIntents.when(() -> PaymentIntent.create(any(PaymentIntentCreateParams.class)))
        .thenThrow(new CardException("message", "req_1", code, null, null, null, 402, null));
    Order order = order("pm_1");
    DataException e = assertThrows(DataException.class, () -> StripePaymentCommand.chargeOrder(order));
    assertNotPaid(order);
    return e.getMessage();
  }

  @Test
  void aRetiredCardTokenIsNotSentToStripe() {
    Order order = order("tok_1");
    assertThrows(DataException.class, () -> StripePaymentCommand.chargeOrder(order));
    assertNotPaid(order);
    paymentIntents.verify(() -> PaymentIntent.create(any(PaymentIntentCreateParams.class)), never());
  }

  @Test
  void thePaymentMethodAndCardAreSavedToTheCart() throws Exception {
    PaymentMethod paymentMethod = ApiResource.GSON.fromJson(
        "{\"id\":\"pm_1\",\"object\":\"payment_method\",\"type\":\"card\",\"card\":{\"brand\":\"visa\",\"last4\":\"4242\"}}",
        PaymentMethod.class);
    try (MockedStatic<PaymentMethod> paymentMethods = mockStatic(PaymentMethod.class)) {
      paymentMethods.when(() -> PaymentMethod.retrieve("pm_1")).thenReturn(paymentMethod);
      Cart cart = new Cart();
      StripePaymentCommand.validatePaymentMethod(cart, "pm_1");
      assertEquals("pm_1", cart.getPaymentToken());
      assertEquals("Visa", cart.getCard().getBrand());
      assertEquals("4242", cart.getCard().getLast4());
    }
  }

  @Test
  void aMissingOrRetiredValueIsNotAcceptedByThePaymentForm() {
    try (MockedStatic<PaymentMethod> paymentMethods = mockStatic(PaymentMethod.class)) {
      for (String value : new String[] {null, "", "tok_1"}) {
        Cart cart = new Cart();
        assertThrows(DataException.class, () -> StripePaymentCommand.validatePaymentMethod(cart, value));
        assertNull(cart.getPaymentToken());
      }
      paymentMethods.verify(() -> PaymentMethod.retrieve(anyString()), never());
    }
  }
}
