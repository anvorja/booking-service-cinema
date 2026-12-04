package co.cinemaplus.booking.usecase.syncdirectory;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.gateways.Directory;

/** Mantiene las copias locales de personas y películas. */
public class SyncDirectoryUseCase {
    private final Directory directory;

    public SyncDirectoryUseCase(Directory directory) {
        this.directory = directory;
    }

    public void register(Buyer buyer) {
        directory.saveBuyer(buyer);
    }

    public void setBuyerActive(int id, boolean active) {
        directory.setBuyerActive(id, active);
    }

    public void addMovie(MovieChange movie) {
        directory.addMovie(movie);
    }

    public void updateMovie(MovieChange change) {
        directory.updateMovie(change);
    }
}
