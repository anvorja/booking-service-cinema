package co.cinemaplus.booking.scheduler;

import co.cinemaplus.booking.model.exceptions.OperationInProgressException;
import co.cinemaplus.booking.usecase.reconcilepurchases.ReconcilePurchasesUseCase;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class ReconciliationJob {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final ReconcilePurchasesUseCase reconcilePurchases;

    public ReconciliationJob(ReconcilePurchasesUseCase reconcilePurchases) {
        this.reconcilePurchases = reconcilePurchases;
    }

    @Scheduled(fixedDelayString = "${booking.checkout.retry-interval-seconds}", timeUnit = TimeUnit.SECONDS)
    public void run() {
        try {
            reconcilePurchases.reconcile();
        } catch (OperationInProgressException e) {
            log.debug("Otra copia ya lo está haciendo");
        } catch (RuntimeException e) {
            log.warn("Reconciliación de compras interrumpida, se reintenta: {}", e.toString());
        }
    }
}
