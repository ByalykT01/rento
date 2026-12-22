package pl.rento.discovery;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class ListingPageController {
    @GetMapping({"/listings/{id}", "/owner", "/messages", "/trips"})
    String page() {
        return "forward:/index.html";
    }
}
