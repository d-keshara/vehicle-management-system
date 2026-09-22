package com.lankaautocare.api.dto;

import java.util.Map;

public class ServiceCompletionRequest {

    private Map<Long, Integer> partsUsed;
    private String technicianNotes;

    // NEW: Capture the labor charge from the frontend
    private Double laborCharge;

    public Map<Long, Integer> getPartsUsed() {
        return partsUsed;
    }

    public void setPartsUsed(Map<Long, Integer> partsUsed) {
        this.partsUsed = partsUsed;
    }

    public String getTechnicianNotes() {
        return technicianNotes;
    }

    public void setTechnicianNotes(String technicianNotes) {
        this.technicianNotes = technicianNotes;
    }

    public Double getLaborCharge() {
        return laborCharge;
    }

    public void setLaborCharge(Double laborCharge) {
        this.laborCharge = laborCharge;
    }
}