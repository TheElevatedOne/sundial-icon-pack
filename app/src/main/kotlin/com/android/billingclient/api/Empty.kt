package com.android.billingclient.api

/*
 * Google Play's payment library is closed source and not in this app (see app/build.gradle). Blueprint
 * has a class for donations that Android loads with the first page although donations are off. It
 * needs these three names, and nothing ever calls them.
 */
interface BillingClientStateListener

interface PurchasesUpdatedListener

abstract class BillingClient {
    abstract fun endConnection()
}
