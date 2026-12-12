package vn.netfashion.commerce.settings;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/settings")
public class StoreSettingsController {
    private final StoreSettingsService settings;

    public StoreSettingsController(StoreSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping("/public")
    ApiEnvelope<Map<String, Object>> publicSettings() {
        return ApiEnvelope.ok(settings.publicPayload());
    }
}
