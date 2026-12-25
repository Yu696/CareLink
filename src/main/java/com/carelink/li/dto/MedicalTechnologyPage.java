package com.carelink.li.dto;

import java.util.List;

public record MedicalTechnologyPage(List<MedicalTechnologyView> items, int page, int size, long total) {}
