package com.bonbon.backend.commerce.order.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.entity.ReviewPhoto;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewPhotoRepository extends JpaRepository<ReviewPhoto, ReviewPhoto.Key> {

    List<ReviewPhoto> findByReviewIdInOrderByReviewIdAscPositionAsc(Collection<UUID> reviewIds);

    @Modifying
    @Query("delete from ReviewPhoto p where p.reviewId = :reviewId")
    void deleteByReview(@Param("reviewId") UUID reviewId);
}
