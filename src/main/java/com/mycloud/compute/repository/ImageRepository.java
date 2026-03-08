package com.mycloud.compute.repository;

import com.mycloud.compute.storage.Image;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link Image} entities.
 * Requirements: 6.7
 */
public interface ImageRepository {

    /** Returns the image with the given ID, or empty if not found. O(1). */
    Optional<Image> findById(String imageId);

    /** Returns all images owned by the given owner. */
    List<Image> findByOwnerId(String ownerId);

    /** Returns all images matching the given architecture (e.g. "x86_64", "arm64"). */
    List<Image> findByArchitecture(String architecture);

    /** Persists or replaces an image. */
    void save(Image image);

    /** Removes the image with the given ID. */
    void delete(String imageId);
}
