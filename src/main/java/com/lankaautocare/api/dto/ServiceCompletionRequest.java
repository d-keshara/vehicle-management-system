package com.lankaautocare.api.dto;

import java.util.Map;

public class ServiceCompletionRequest {

    // A map where Key = Part ID, Value = Quantity Used
    private Map<Long, Integer> partsUsed;

    public Map<Long, Integer> getPartsUsed() {
        return partsUsed;
    }

    public void setPartsUsed(Map<Long, Integer> partsUsed) {
        this.partsUsed = partsUsed;
    }
}