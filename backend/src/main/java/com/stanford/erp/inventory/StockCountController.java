package com.stanford.erp.inventory;

import com.stanford.erp.inventory.StockCountDtos.AddLineRequest;
import com.stanford.erp.inventory.StockCountDtos.ApproveRequest;
import com.stanford.erp.inventory.StockCountDtos.CountSummary;
import com.stanford.erp.inventory.StockCountDtos.CountView;
import com.stanford.erp.inventory.StockCountDtos.LineView;
import com.stanford.erp.inventory.StockCountDtos.ReasonRequest;
import com.stanford.erp.inventory.StockCountDtos.RecordRequest;
import com.stanford.erp.inventory.StockCountDtos.SettingsRequest;
import com.stanford.erp.inventory.StockCountDtos.SettingsView;
import com.stanford.erp.inventory.StockCountDtos.StartRequest;
import com.stanford.erp.inventory.StockCountDtos.SubmitRequest;
import com.stanford.erp.inventory.StockCountService.Result;
import com.stanford.erp.inventory.StockDtos.Paged;
import com.stanford.erp.inventory.StockDtos.WarehouseView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 201 when something is created, 200 when a retry returns the original or the product was already on the sheet. */
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
public class StockCountController {

    private final StockCountService service;

    public StockCountController(StockCountService service) {
        this.service = service;
    }

    @GetMapping("/inventory/settings")
    public SettingsView settings(@PathVariable UUID companyId) {
        return service.settings(companyId);
    }

    @PutMapping("/inventory/settings")
    public SettingsView updateSettings(@PathVariable UUID companyId, @Valid @RequestBody SettingsRequest body) {
        return service.updateSettings(companyId, body);
    }

    @GetMapping("/stock-counts/warehouses")
    public List<WarehouseView> warehouses(@PathVariable UUID companyId) {
        return service.warehouses(companyId);
    }

    @GetMapping("/stock-counts")
    public Paged<CountSummary> list(@PathVariable UUID companyId,
                                    @RequestParam(required = false) UUID warehouseId,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "25") int size) {
        return service.list(companyId, warehouseId, status, page, size);
    }

    @PostMapping("/stock-counts")
    public ResponseEntity<CountView> start(@PathVariable UUID companyId, @Valid @RequestBody StartRequest body) {
        return respond(service.start(companyId, body));
    }

    @GetMapping("/stock-counts/{id}")
    public CountView get(@PathVariable UUID companyId, @PathVariable UUID id) {
        return service.get(companyId, id);
    }

    @GetMapping("/stock-counts/{id}/lines")
    public Paged<LineView> lines(@PathVariable UUID companyId, @PathVariable UUID id,
                                 @RequestParam(defaultValue = "ALL") String show,
                                 @RequestParam(required = false) String q,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "50") int size) {
        return service.lines(companyId, id, show, q, page, size);
    }

    @PostMapping("/stock-counts/{id}/lines")
    public ResponseEntity<LineView> addLine(@PathVariable UUID companyId, @PathVariable UUID id,
                                            @Valid @RequestBody AddLineRequest body) {
        return respond(service.addLine(companyId, id, body));
    }

    @PutMapping("/stock-counts/{id}/lines/{lineId}")
    public LineView record(@PathVariable UUID companyId, @PathVariable UUID id, @PathVariable UUID lineId,
                           @Valid @RequestBody RecordRequest body) {
        return service.record(companyId, id, lineId, body);
    }

    @PostMapping("/stock-counts/{id}/submit")
    public CountView submit(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody SubmitRequest body) {
        return service.submit(companyId, id, body);
    }

    @PostMapping("/stock-counts/{id}/send-back")
    public CountView sendBack(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        return service.sendBack(companyId, id, body);
    }

    @PostMapping("/stock-counts/{id}/cancel")
    public CountView cancel(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        return service.cancel(companyId, id, body);
    }

    @PostMapping("/stock-counts/{id}/approve")
    public CountView approve(@PathVariable UUID companyId, @PathVariable UUID id, @Valid @RequestBody ApproveRequest body) {
        return service.approve(companyId, id, body);
    }

    private static <T> ResponseEntity<T> respond(Result<T> result) {
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.body());
    }
}
