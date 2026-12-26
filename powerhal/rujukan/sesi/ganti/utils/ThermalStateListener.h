#pragma once
#include "all.h"
namespace aidl::google::hardware::power::impl::pixel { using ::aidl::android::hardware::thermal::ThrottlingSeverity; struct ThermalStateListener { static ThermalStateListener *getInstance() { static ThermalStateListener t; return &t; } ThrottlingSeverity getThermalThrotSev() { return ThrottlingSeverity::NONE; } }; }
