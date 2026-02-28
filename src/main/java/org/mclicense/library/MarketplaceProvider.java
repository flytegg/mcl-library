package org.mclicense.library;

// Supported marketplaces: Polymart, BuiltByBit
public class MarketplaceProvider {
    private static String pmPlaceholder = "%%__POLYMART__%%";
    private static String pmLicense = "%%__LICENSE__%%";
    private static String pmUser = "%%__USER__%%";

    private static String bbbLicense = "%%__BBB_LICENSE__%%";

    protected static String getHardcodedLicense() {
        if (!bbbLicense.startsWith("%%__")) {
            return bbbLicense;
        } else if (pmPlaceholder.equals("1") && !pmLicense.startsWith("%%__")) {
            return "pm_" + pmLicense;
        }
        return null;
    }

    protected static String getPolymartUserId() {
        if (pmPlaceholder.equals("1") && !pmUser.startsWith("%%__")) {
            return pmUser;
        }
        return null;
    }
}
