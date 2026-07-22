package com.clinova.lead;

/** Where a lead came from. Simple enum — no campaign-tracking infrastructure (deferred). */
public enum LeadSource {
    REFERRAL,
    WALK_IN,
    WEBSITE,
    CAMPAIGN
}
