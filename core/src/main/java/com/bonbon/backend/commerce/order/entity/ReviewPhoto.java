package com.bonbon.backend.commerce.order.entity;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/** One of up to five photos on a review, in the order the customer added them; it goes with the review. */
@Entity
@Table(schema = "ordering", name = "review_photos")
@IdClass(ReviewPhoto.Key.class)
public class ReviewPhoto {

    @Id
    @Column(name = "review_id", nullable = false, updatable = false)
    private UUID reviewId;

    @Id
    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "photo_key", nullable = false, updatable = false, columnDefinition = "text")
    private String photoKey;

    protected ReviewPhoto() {
    }

    public ReviewPhoto(UUID reviewId, int position, String photoKey) {
        this.reviewId = reviewId;
        this.position = position;
        this.photoKey = photoKey;
    }

    public UUID getReviewId() {
        return reviewId;
    }

    public int getPosition() {
        return position;
    }

    public String getPhotoKey() {
        return photoKey;
    }

    public record Key(UUID reviewId, int position) implements Serializable {
        public Key() {
            this(null, 0);
        }
    }
}
