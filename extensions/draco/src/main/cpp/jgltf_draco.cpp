#include <jni.h>

#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>

#include "draco/attributes/geometry_attribute.h"
#include "draco/compression/config/compression_shared.h"
#include "draco/compression/decode.h"
#include "draco/compression/expert_encode.h"
#include "draco/core/encoder_buffer.h"
#include "draco/mesh/mesh.h"

namespace {

// The JNI protocol uses Java DataInputStream/DataOutputStream byte order.
class Input {
 public:
  explicit Input(const std::vector<char>& data) : data_(data) {}

  uint32_t Integer() {
    uint32_t value = 0;
    for (int i = 0; i < 4; ++i) value = (value << 8) | Byte();
    return value;
  }

  double Number() {
    const uint64_t high = Integer();
    const uint64_t bits = (high << 32) | Integer();
    double value;
    std::memcpy(&value, &bits, sizeof(value));
    return value;
  }

  size_t Remaining() const { return data_.size() - offset_; }

 private:
  uint8_t Byte() {
    if (offset_ >= data_.size()) throw std::runtime_error("Truncated Draco encode request");
    return static_cast<uint8_t>(data_[offset_++]);
  }

  const std::vector<char>& data_;
  size_t offset_ = 0;
};

class Output {
 public:
  void Integer(uint32_t value) {
    for (int shift = 24; shift >= 0; shift -= 8) bytes.push_back(static_cast<char>(value >> shift));
  }

  void Number(double value) {
    uint64_t bits;
    std::memcpy(&bits, &value, sizeof(bits));
    Integer(static_cast<uint32_t>(bits >> 32));
    Integer(static_cast<uint32_t>(bits));
  }

  void String(const std::string& value) {
    Integer(value.size());
    bytes.insert(bytes.end(), value.begin(), value.end());
  }

  std::vector<char> bytes;
};

std::vector<char> ReadBytes(JNIEnv* env, jbyteArray input) {
  std::vector<char> bytes(env->GetArrayLength(input));
  if (!bytes.empty()) env->GetByteArrayRegion(input, 0, bytes.size(), reinterpret_cast<jbyte*>(bytes.data()));
  return bytes;
}

jbyteArray WriteBytes(JNIEnv* env, const char* data, size_t size) {
  if (size > std::numeric_limits<jsize>::max()) throw std::runtime_error("Draco result is too large");
  const auto result = env->NewByteArray(static_cast<jsize>(size));
  if (result && size) env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte*>(data));
  return result;
}

void ThrowIo(JNIEnv* env, const std::exception& error) {
  if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
}

int GltfComponent(draco::DataType type) {
  switch (type) {
    case draco::DT_INT8: return 5120;
    case draco::DT_UINT8: return 5121;
    case draco::DT_INT16: return 5122;
    case draco::DT_UINT16: return 5123;
    case draco::DT_UINT32: return 5125;
    case draco::DT_FLOAT32: return 5126;
    default: throw std::runtime_error("Unsupported Draco attribute component type");
  }
}

draco::DataType DracoComponent(uint32_t type) {
  switch (type) {
    case 5120: return draco::DT_INT8;
    case 5121: return draco::DT_UINT8;
    case 5122: return draco::DT_INT16;
    case 5123: return draco::DT_UINT16;
    case 5125: return draco::DT_UINT32;
    case 5126: return draco::DT_FLOAT32;
    default: throw std::runtime_error("Unsupported glTF attribute component type");
  }
}

template <typename T>
double RawComponent(const uint8_t* address) {
  T value;
  std::memcpy(&value, address, sizeof(value));
  return value;
}

double RawComponent(draco::DataType type, const uint8_t* address) {
  switch (type) {
    case draco::DT_INT8: return RawComponent<int8_t>(address);
    case draco::DT_UINT8: return RawComponent<uint8_t>(address);
    case draco::DT_INT16: return RawComponent<int16_t>(address);
    case draco::DT_UINT16: return RawComponent<uint16_t>(address);
    case draco::DT_INT32: return RawComponent<int32_t>(address);
    case draco::DT_UINT32: return RawComponent<uint32_t>(address);
    case draco::DT_FLOAT32: return RawComponent<float>(address);
    default: throw std::runtime_error("Unsupported Draco attribute component type");
  }
}

const uint8_t* MappedAddress(const draco::PointAttribute& attribute, draco::PointIndex point) {
  if (!attribute.is_mapping_identity() && point.value() >= attribute.indices_map_size()) {
    throw std::runtime_error("Draco point is outside its attribute mapping");
  }
  const auto mapped = attribute.mapped_index(point);
  if (mapped.value() >= attribute.size() || !attribute.buffer()) {
    throw std::runtime_error("Invalid Draco attribute value index");
  }
  const auto size = attribute.num_components() * draco::DataTypeLength(attribute.data_type());
  const auto offset = attribute.GetBytePos(mapped);
  const auto buffer_size = attribute.buffer()->data_size();
  if (offset < 0 || size <= 0 || static_cast<uint64_t>(offset) > buffer_size ||
      static_cast<size_t>(size) > buffer_size - static_cast<uint64_t>(offset)) {
    throw std::runtime_error("Invalid Draco attribute byte range");
  }
  return attribute.GetAddress(mapped);
}

void WriteAttribute(const draco::Mesh& mesh, const draco::PointAttribute& attribute, Output* output) {
  const int width = attribute.num_components();
  if (width < 1 || width > 4) throw std::runtime_error("Unsupported Draco attribute width");
  output->Integer(width);
  output->Integer(GltfComponent(attribute.data_type()));
  output->Integer(attribute.normalized());
  const int component_size = draco::DataTypeLength(attribute.data_type());
  for (draco::PointIndex point(0); point < mesh.num_points(); ++point) {
    const auto* address = MappedAddress(attribute, point);
    for (int component = 0; component < width; ++component) {
      output->Number(RawComponent(attribute.data_type(), address + component * component_size));
    }
  }
}

void WriteMaterials(const draco::Mesh& mesh, Output* output) {
  const auto* metadata = mesh.GetAttributeMetadataByStringEntry("name", "material");
  if (!metadata) throw std::runtime_error("Draco is missing material attribute metadata");
  const auto* attribute = mesh.GetAttributeByUniqueId(metadata->att_unique_id());
  if (!attribute || attribute->num_components() != 1 || attribute->normalized() ||
      attribute->data_type() == draco::DT_FLOAT32) {
    throw std::runtime_error("Invalid Draco material attribute");
  }
  std::map<int32_t, std::string> names;
  for (const auto& entry : metadata->entries()) {
    int32_t id;
    if (entry.first != "name" && entry.first != "file_name" &&
        entry.second.GetValue(&id) && !names.emplace(id, entry.first).second) {
      throw std::runtime_error("Ambiguous Draco material ID");
    }
  }
  for (draco::FaceIndex face(0); face < mesh.num_faces(); ++face) {
    const auto& points = mesh.face(face);
    const double value = RawComponent(attribute->data_type(), MappedAddress(*attribute, points[0]));
    if (value < 0 || value > std::numeric_limits<int32_t>::max()) {
      throw std::runtime_error("Invalid Draco material ID");
    }
    const auto name = names.find(static_cast<int32_t>(value));
    if (name == names.end()) throw std::runtime_error("Unresolved Draco material ID");
    for (unsigned corner = 1; corner < 3; ++corner) {
      if (value != RawComponent(attribute->data_type(), MappedAddress(*attribute, points[corner]))) {
        throw std::runtime_error("A Draco triangle has multiple material IDs");
      }
    }
    output->String(name->second);
  }
}

template <typename T>
void FillAttribute(draco::PointAttribute* attribute, uint32_t point_count, Input* input) {
  for (uint32_t point = 0; point < point_count; ++point) {
    T values[4];
    for (int component = 0; component < attribute->num_components(); ++component) {
      const double value = input->Number();
      if (!std::isfinite(value) || value < std::numeric_limits<T>::lowest() ||
          value > std::numeric_limits<T>::max()) throw std::runtime_error("Attribute value is out of range");
      values[component] = static_cast<T>(value);
    }
    attribute->SetAttributeValue(draco::AttributeValueIndex(point), values);
  }
}

void ReadAttribute(draco::Mesh* mesh, Input* input) {
  const auto kind = input->Integer();
  const auto width = input->Integer();
  const auto type = DracoComponent(input->Integer());
  const bool normalized = input->Integer() != 0;
  if (kind >= draco::GeometryAttribute::NAMED_ATTRIBUTES_COUNT || width < 1 || width > 4) {
    throw std::runtime_error("Invalid Draco attribute descriptor");
  }
  if (mesh->num_points() > input->Remaining() / (width * sizeof(double))) {
    throw std::runtime_error("Truncated Draco attribute data");
  }
  draco::GeometryAttribute descriptor;
  descriptor.Init(static_cast<draco::GeometryAttribute::Type>(kind), nullptr, width, type,
                  normalized, width * draco::DataTypeLength(type), 0);
  const int id = mesh->AddAttribute(descriptor, true, mesh->num_points());
  if (id < 0) throw std::runtime_error("Cannot add Draco attribute");
  auto* attribute = mesh->attribute(id);
  switch (type) {
    case draco::DT_INT8: FillAttribute<int8_t>(attribute, mesh->num_points(), input); break;
    case draco::DT_UINT8: FillAttribute<uint8_t>(attribute, mesh->num_points(), input); break;
    case draco::DT_INT16: FillAttribute<int16_t>(attribute, mesh->num_points(), input); break;
    case draco::DT_UINT16: FillAttribute<uint16_t>(attribute, mesh->num_points(), input); break;
    case draco::DT_UINT32: FillAttribute<uint32_t>(attribute, mesh->num_points(), input); break;
    case draco::DT_FLOAT32: FillAttribute<float>(attribute, mesh->num_points(), input); break;
    default: throw std::runtime_error("Unsupported glTF attribute component type");
  }
}

}  // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_aitorgf_jgltf_extensions_draco_NativeDracoCodec_decodeNative(
    JNIEnv* env, jobject, jbyteArray input, jintArray attribute_ids, jboolean read_materials) {
  try {
    const auto bytes = ReadBytes(env, input);
    if (bytes.empty()) throw std::runtime_error("Empty Draco bitstream");
    draco::DecoderBuffer buffer;
    buffer.Init(bytes.data(), bytes.size());
    draco::Decoder decoder;
    auto decoded = decoder.DecodeMeshFromBuffer(&buffer);
    if (!decoded.ok()) throw std::runtime_error(decoded.status().error_msg());
    const auto mesh = std::move(decoded).value();
    if (!mesh || !mesh->num_points() || !mesh->num_faces()) throw std::runtime_error("Expected a non-empty Draco mesh");
    Output output;
    output.Integer(mesh->num_points());
    output.Integer(mesh->num_faces());
    for (draco::FaceIndex face(0); face < mesh->num_faces(); ++face) {
      for (const auto point : mesh->face(face)) {
        if (point >= mesh->num_points()) throw std::runtime_error("Invalid Draco face index");
        output.Integer(point.value());
      }
    }
    std::vector<jint> ids(env->GetArrayLength(attribute_ids));
    env->GetIntArrayRegion(attribute_ids, 0, ids.size(), ids.data());
    for (const auto id : ids) {
      const auto* attribute = mesh->GetAttributeByUniqueId(id);
      if (!attribute) throw std::runtime_error("Missing Draco attribute " + std::to_string(id));
      WriteAttribute(*mesh, *attribute, &output);
    }
    if (read_materials) WriteMaterials(*mesh, &output);
    return WriteBytes(env, output.bytes.data(), output.bytes.size());
  } catch (const std::exception& error) {
    ThrowIo(env, error);
    return nullptr;
  }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_aitorgf_jgltf_extensions_draco_NativeDracoCodec_encodeNative(
    JNIEnv* env, jobject, jbyteArray input, jintArray attribute_ids, jintArray quantization_bits) {
  try {
    const auto bytes = ReadBytes(env, input);
    Input request(bytes);
    draco::Mesh mesh;
    mesh.set_num_points(request.Integer());
    const auto faces = request.Integer();
    if (faces == 0 || mesh.num_points() == 0 || faces > request.Remaining() / (3 * sizeof(uint32_t))) {
      throw std::runtime_error("Invalid Draco encode geometry size");
    }
    mesh.SetNumFaces(faces);
    for (draco::FaceIndex face(0); face < faces; ++face) {
      draco::Mesh::Face points;
      for (auto& point : points) {
        const auto index = request.Integer();
        if (index >= mesh.num_points()) throw std::runtime_error("Draco index is out of range");
        point = draco::PointIndex(index);
      }
      mesh.SetFace(face, points);
    }
    std::vector<jint> ids(env->GetArrayLength(attribute_ids));
    for (size_t index = 0; index < ids.size(); ++index) {
      ReadAttribute(&mesh, &request);
      ids[index] = mesh.attribute(index)->unique_id();
    }
    if (static_cast<size_t>(env->GetArrayLength(quantization_bits)) != ids.size()) {
      throw std::runtime_error("Invalid Draco quantization descriptor");
    }
    std::vector<jint> bits(ids.size());
    env->GetIntArrayRegion(quantization_bits, 0, bits.size(), bits.data());
    if (env->ExceptionCheck()) return nullptr;
    draco::ExpertEncoder encoder(mesh);
    encoder.SetEncodingMethod(draco::MESH_SEQUENTIAL_ENCODING);
    for (size_t index = 0; index < bits.size(); ++index) {
      if (bits[index] < 0 || bits[index] > 30) throw std::runtime_error("Invalid Draco quantization bit count");
      if (bits[index] > 0) encoder.SetAttributeQuantization(index, bits[index]);
    }
    draco::EncoderBuffer buffer;
    const auto status = encoder.EncodeToBuffer(&buffer);
    if (!status.ok()) throw std::runtime_error(status.error_msg());
    env->SetIntArrayRegion(attribute_ids, 0, ids.size(), ids.data());
    return WriteBytes(env, buffer.data(), buffer.size());
  } catch (const std::exception& error) {
    ThrowIo(env, error);
    return nullptr;
  }
}
