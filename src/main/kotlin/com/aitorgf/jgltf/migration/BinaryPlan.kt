package com.aitorgf.jgltf.migration

/** Binary changes that the structural migration collects for [BinaryMigration]. */
internal class BinaryPlan {
    /** JSON Pointer of the source accessor of each migrated accessor index. */
    val accessorPaths = mutableListOf<String>()

    /** Accessor indices used as `POSITION`, which glTF 2.0 requires to have bounds. */
    val positions = LinkedHashSet<Int>()

    /** Accessor indices used as animation inputs, which glTF 2.0 requires to have bounds. */
    val animationInputs = LinkedHashSet<Int>()

    /** Accessor indices used as `JOINTS_n`, which glTF 2.0 requires to be unsigned bytes or shorts. */
    val joints = LinkedHashSet<Int>()

    /** Node index of each glTF 1.0 joint name. */
    val jointNames = HashMap<String, Int>()

    /** Non-identity bind shape matrix of each skin index, with the JSON Pointer of the source skin. */
    val bindShapes = LinkedHashMap<Int, Pair<DoubleArray, String>>()
}
