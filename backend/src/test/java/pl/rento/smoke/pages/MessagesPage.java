package pl.rento.smoke.pages;

import com.codeborne.selenide.SelenideDriver;
import com.codeborne.selenide.SelenideElement;
import com.codeborne.selenide.ElementsCollection;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;

public record MessagesPage(SelenideDriver browser) {
    public void openConversation(String conversation) {
        browser.open("/messages?conversation=" + conversation);
    }

    public SelenideElement heading() {
        return browser.$("h1");
    }

    public SelenideElement history() {
        return browser.$("[aria-label='Message history']");
    }

    public ElementsCollection messages() {
        return history().$$("li p");
    }

    public SelenideElement firstMessage() {
        return history().$("li p");
    }

    public SelenideElement firstSender() {
        return history().$("li strong");
    }

    public SelenideElement selectedConversation() {
        return browser.$("[aria-label='Conversations'] [aria-current='page']");
    }

    public SelenideElement conversation(String title) {
        return browser.$("[aria-label='Conversations']").$$("a").findBy(text(title));
    }

    public SelenideElement allConversations() {
        return browser.$$("a").findBy(exactText("All conversations"));
    }

    public SelenideElement content() {
        return browser.$("main");
    }

    public void loadOlderMessages() {
        browser.$$("button").findBy(exactText("Load older messages")).click();
    }

    public void markAsRead() {
        browser.$$("button").findBy(exactText("Mark as read")).click();
    }
}
