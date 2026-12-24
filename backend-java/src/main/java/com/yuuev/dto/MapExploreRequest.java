package com.yuuev.dto;

import com.yuuev.vo.MapPlaceVO;
import lombok.Data;

@Data
public class MapExploreRequest {
    private String cityCode;
    private MapPlaceVO place;
    private String modelId;
    private String freeProviderCode;
    private boolean forceRefresh;
}
