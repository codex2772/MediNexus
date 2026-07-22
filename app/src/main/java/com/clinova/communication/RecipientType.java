package com.clinova.communication;

/** Who a message is addressed to. A message references a Lead OR a Patient — never both (ADR-0018 §2). */
public enum RecipientType {
    LEAD,
    PATIENT
}
