#pragma once
#include "../AdpfTypes.h"
namespace aidl::google::hardware::power::impl::pixel { struct TgidTypeChecker { static std::shared_ptr<TgidTypeChecker> getInstance() { static auto p = std::make_shared<TgidTypeChecker>(); return p; } ProcessTag getProcessTag(int) { return ProcessTag::DEFAULT; } bool isValid() { return false; } }; }
