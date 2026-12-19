package com.rushcrew.product.presentation.dto.request;

import com.rushcrew.product.application.command.CreateProductCommand;
import com.rushcrew.product.domain.vo.Category;
import com.rushcrew.product.domain.vo.Price;
import com.rushcrew.product.domain.vo.ProductInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;

public record CreateProductRequest(

    Long sellerId, // MASTER만 채우는 값 (판매자ID 지정을 위해 받아오는 값)

    @NotBlank(message = "회사명을 입력해주세요.")
    String companyName,

    @NotBlank(message = "상품명을 입력해주세요.")
    String productName,

    @NotBlank(message = "상품 설명을 입력해주세요.")
    String description,

    @NotNull(message = "가격을 입력해주세요.")
    @PositiveOrZero(message = "가격은 0원 이상이어야 합니다.")
    Long price,

    @NotNull(message = "카테고리를 선택해주세요.")
    Category category,

    String imageUrl,

    @NotEmpty(message = "옵션을 1개 이상 추가해주세요.") @Valid
    List<CreateOptionRequest> optionRequests
) {

    public CreateProductCommand toCommand() {
        return new CreateProductCommand(
            this.sellerId(),
            this.companyName(),
            ProductInfo.of(this.productName(), this.description()),
            Price.of(this.price()),
            this.category(),
            this.imageUrl(),
            this.optionRequests().stream().map(CreateOptionRequest::toCommand).toList()
        );
    }
}
