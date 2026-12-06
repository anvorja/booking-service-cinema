package co.cinemaplus.booking.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import co.cinemaplus.booking.model.exceptions.BookingException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PaymentClientTest {
    private final Http http = mock(Http.class);
    private final PaymentCircuit circuit = mock(PaymentCircuit.class);
    private final PaymentClient payments = new PaymentClient(http, circuit,
            new ServiceSettings("http://catalog", 10, "http://payment", "interno"), JsonMapper.shared());

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> refunded() {
        final HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"refund_status\": \"voided\", \"detail\": \"Anulada\"}");
        return response;
    }

    @Test
    void aRefundThatNeverLeft_shouldBeRetried() throws IOException {
        final HttpResponse<String> ok = refunded();
        when(http.post(anyString(), anyString(), anyString(), any(Duration.class))).thenThrow(new ConnectException("rechazada")).thenReturn(ok);

        assertThat(payments.request(7).status()).isEqualTo("voided");
        verify(http, times(2)).post(anyString(), anyString(), anyString(), any(Duration.class));
    }

    @Test
    void aRefundThatPaymentReceived_shouldNotBeRepeated() throws IOException {
        when(http.post(anyString(), anyString(), anyString(), any(Duration.class))).thenThrow(new HttpTimeoutException("sin respuesta"));

        assertThatThrownBy(() -> payments.request(7)).isInstanceOf(BookingException.class);
        verify(http, times(1)).post(anyString(), anyString(), anyString(), any(Duration.class));
        verify(circuit).failed();
    }

    @Test
    void paymentDownEveryTime_shouldGiveUpAfterThreeAttempts() throws IOException {
        when(http.post(anyString(), anyString(), anyString(), any(Duration.class))).thenThrow(new ConnectException("rechazada"));

        assertThatThrownBy(() -> payments.request(7)).isInstanceOf(BookingException.class);
        verify(http, times(Backoff.ATTEMPTS)).post(anyString(), anyString(), anyString(), any(Duration.class));
        verify(circuit, times(1)).failed();
    }
}
