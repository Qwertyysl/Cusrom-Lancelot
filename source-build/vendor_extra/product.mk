# =====================================================================
#  Customisasi ROM lancelot
#  Fail ini disalin ke $SRC_DIR/vendor/extra/ dan dimuatkan secara automatik
#  oleh vendor/lineage/config/common.mk — tak perlu ubah device tree.
# =====================================================================

# ---- GApps minimum (MindTheGapps) ----
ifeq ($(WITH_MTG),true)
$(call inherit-product-if-exists, vendor/gapps/arm64/arm64-vendor.mk)
endif

# ---- Identiti build ----
PRODUCT_PRODUCT_PROPERTIES += \
    ro.lancelot.custom=1
