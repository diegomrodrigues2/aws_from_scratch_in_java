package com.mycloud.compute.storage;

import com.mycloud.compute.repository.ImageRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Administers immutable boot templates (Images/AMIs).
 * Provides CRUD operations and lookup by imageId.
 * Requirements: 6.7
 */
public final class ImageService {

    private final ImageRepository imageRepository;

    public ImageService(ImageRepository imageRepository) {
        this.imageRepository = Objects.requireNonNull(imageRepository, "imageRepository must not be null");
    }

    /**
     * Registers a new image. The imageId is generated automatically.
     *
     * @param name         human-readable name
     * @param description  optional description
     * @param architecture "x86_64" or "arm64"
     * @param sizeGB       image size in GB
     * @param ownerId      account that owns this image
     * @return the persisted Image
     */
    public Image registerImage(String name, String description,
                               String architecture, long sizeGB, String ownerId) {
        String imageId = "ami-" + UUID.randomUUID().toString().replace("-", "").substring(0, 17);
        Image image = new Image(imageId, name, description, architecture, sizeGB, ownerId,
                System.currentTimeMillis());
        imageRepository.save(image);
        return image;
    }

    /**
     * Looks up an image by its ID.
     *
     * @param imageId the image identifier
     * @return the image, or empty if not found
     */
    public Optional<Image> findById(String imageId) {
        return imageRepository.findById(imageId);
    }

    /**
     * Returns all images owned by the given account.
     *
     * @param ownerId the owner account ID
     * @return unmodifiable list of images
     */
    public List<Image> findByOwner(String ownerId) {
        return imageRepository.findByOwnerId(ownerId);
    }

    /**
     * Returns all images matching the given architecture.
     *
     * @param architecture "x86_64" or "arm64"
     * @return unmodifiable list of images
     */
    public List<Image> findByArchitecture(String architecture) {
        return imageRepository.findByArchitecture(architecture);
    }

    /**
     * Deregisters an image by ID.
     *
     * @param imageId the image to remove
     */
    public void deregisterImage(String imageId) {
        imageRepository.delete(imageId);
    }
}
