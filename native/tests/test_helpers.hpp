#pragma once

#include <doctest/doctest.h>

#include "animpro/scene/scene.hpp"

namespace doctest {
template <>
struct StringMaker<animpro::scene::ErrorCode> {
    static String convert(const animpro::scene::ErrorCode& value) {
        return String(animpro::scene::errorCodeName(value).c_str());
    }
};
} // namespace doctest

inline animpro::scene::CreateNodeDesc makeNode(
    std::optional<std::string> explicitId,
    std::string name,
    animpro::scene::ObjectType type,
    std::string collectionId = animpro::scene::Scene::kRootCollectionId,
    std::optional<std::string> parentId = std::nullopt,
    std::optional<std::string> meshDataId = std::nullopt) {
    animpro::scene::CreateNodeDesc d{};
    d.explicitId = std::move(explicitId);
    d.name = std::move(name);
    d.type = type;
    d.collectionId = std::move(collectionId);
    d.parentId = std::move(parentId);
    d.meshDataId = std::move(meshDataId);
    return d;
}
