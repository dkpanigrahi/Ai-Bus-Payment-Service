package com.demo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.CreationTimestamp;

import java.util.Date;

@MappedSuperclass
public class BaseEntity {

    @CreationTimestamp
    @Column(name = "created_date")
    private Date createdDate;

    @CreationTimestamp
    @Column(name = "updated_date")
    private Date updatedDate;

    @Column(name = "is_flag", columnDefinition = "int default 0")
    private int isFlag = 0;
}
