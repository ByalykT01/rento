package pl.rento.smoke.steps;

import java.time.LocalDate;

import com.codeborne.selenide.SelenideDriver;
import pl.rento.smoke.pages.DatePicker;
import pl.rento.smoke.pages.DiscoveryPage;
import pl.rento.smoke.pages.ReservationPanel;

public record ReservationSteps(SelenideDriver browser) {
    public void selectStayDates(LocalDate today, LocalDate checkIn, LocalDate checkOut) {
        var picker = new DatePicker(browser);
        picker.chooseDate("Check-in", "checkIn", today, checkIn);
        picker.chooseDate("Checkout", "checkOut", today, checkOut);
    }

    public void searchForStay(LocalDate today, LocalDate checkIn, LocalDate checkOut) {
        selectStayDates(today, checkIn, checkOut);
        new DiscoveryPage(browser).searchDatesButton().click();
    }

    public void quoteAndHold(ReservationPanel reservation) {
        reservation.requestQuote();
        reservation.holdDates();
    }
}
