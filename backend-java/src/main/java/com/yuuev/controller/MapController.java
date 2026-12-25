package com.yuuev.controller;

import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.common.Result;
import com.yuuev.dto.MapAskRequest;
import com.yuuev.dto.MapExploreRequest;
import com.yuuev.dto.PlanItineraryRequest;
import com.yuuev.dto.SavePlaceRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.AmapService;
import com.yuuev.service.ExtensionService;
import com.yuuev.service.MapAgentService;
import com.yuuev.service.MapItineraryService;
import com.yuuev.service.MapSavedPlaceService;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapItineraryVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.MapPlacesResponseVO;
import com.yuuev.vo.MapSavedPlaceVO;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/map")
public class MapController {

    private final AmapService amapService;
    private final MapAgentService mapAgentService;
    private final MapSavedPlaceService savedPlaceService;
    private final MapItineraryService itineraryService;
    private final ExtensionService extensionService;

    public MapController(
            AmapService amapService,
            MapAgentService mapAgentService,
            MapSavedPlaceService savedPlaceService,
            MapItineraryService itineraryService,
            ExtensionService extensionService
    ) {
        this.amapService = amapService;
        this.mapAgentService = mapAgentService;
        this.savedPlaceService = savedPlaceService;
        this.itineraryService = itineraryService;
        this.extensionService = extensionService;
    }

    @GetMapping("/cities")
    public Result<List<MapCityVO>> listCities(
            @RequestParam(value = "q", required = false) String q
    ) {
        return Result.ok(amapService.searchCities(q));
    }

    @GetMapping("/places")
    public Result<MapPlacesResponseVO> listPlaces(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam(value = "city", defaultValue = "nanjing") String city,
            @RequestParam(value = "type", defaultValue = "all") String type,
            @RequestParam(value = "q", required = false) String q
    ) {
        if (principal != null && !extensionService.isPluginEnabled(principal.userId(), "amap_poi")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「高德 POI 与实时天气」插件，请先重新启用");
        }
        MapPlacesResponseVO resp = amapService.explorePlaces(city, type, q);
        if (principal != null && resp.getPlaces() != null && !resp.getPlaces().isEmpty()) {
            Set<String> savedIds = savedPlaceService.getSavedPoiIds(principal.userId());
            for (MapPlaceVO place : resp.getPlaces()) {
                place.setSaved(savedIds.contains(place.getPoiId()));
            }
        }
        return Result.ok(resp);
    }

    @GetMapping("/places/{poiId}")
    public Result<MapPlaceVO> getPlaceDetail(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("poiId") String poiId,
            @RequestParam(value = "city", defaultValue = "nanjing") String city
    ) {
        if (principal != null && !extensionService.isPluginEnabled(principal.userId(), "amap_poi")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「高德 POI 与实时天气」插件，请先重新启用");
        }
        MapPlaceVO detail = amapService.getPlaceDetail(poiId, city);
        if (principal != null) {
            detail.setSaved(savedPlaceService.getSavedPoiIds(principal.userId()).contains(detail.getPoiId()));
        }
        return Result.ok(detail);
    }

    @PostMapping(value = "/places/{poiId}/explore", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter explorePlace(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("poiId") String poiId,
            @RequestBody(required = false) MapExploreRequest request
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        return mapAgentService.explorePlaceStream(userId, poiId, request);
    }

    @PostMapping(value = "/places/{poiId}/ask", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askPlace(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("poiId") String poiId,
            @Valid @RequestBody MapAskRequest request
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        return mapAgentService.askPlaceStream(userId, poiId, request);
    }

    @GetMapping("/saved-places")
    public Result<List<MapSavedPlaceVO>> listSavedPlaces(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam(value = "city", required = false) String city
    ) {
        return Result.ok(savedPlaceService.listSavedPlaces(principal.userId(), city));
    }

    @PostMapping("/saved-places")
    public Result<MapSavedPlaceVO> savePlace(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody SavePlaceRequest request
    ) {
        return Result.ok(savedPlaceService.savePlace(principal.userId(), request));
    }

    @DeleteMapping("/saved-places/{poiId}")
    public Result<Void> removeSavedPlace(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("poiId") String poiId
    ) {
        savedPlaceService.removeSavedPlace(principal.userId(), poiId);
        return Result.ok();
    }

    @PostMapping("/itineraries/plan")
    public Result<MapItineraryVO> planItinerary(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody PlanItineraryRequest request
    ) {
        return Result.ok(itineraryService.planAndSaveItinerary(principal.userId(), request));
    }

    @GetMapping("/itineraries")
    public Result<List<MapItineraryVO>> listItineraries(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        return Result.ok(itineraryService.listItineraries(principal.userId()));
    }

    @DeleteMapping("/itineraries/{id}")
    public Result<Void> deleteItinerary(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        itineraryService.deleteItinerary(principal.userId(), id);
        return Result.ok();
    }

    @GetMapping("/itineraries/{id}/export")
    public Result<Map<String, String>> exportItinerary(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        return Result.ok(itineraryService.exportItineraryMarkdown(principal.userId(), id));
    }
}
