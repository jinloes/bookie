package com.bookie.intake.api;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record BatchDismissInboxRequest(@NotEmpty @Size(max = 100) List<Long> ids) {}
