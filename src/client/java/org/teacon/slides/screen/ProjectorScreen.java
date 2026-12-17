package org.teacon.slides.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.StringUtils;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.teacon.slides.Slideshow;
import org.teacon.slides.packet.UpdatePayload;
import org.teacon.slides.packet.UpdatePayloadClient;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.projector.ProjectorContainerMenu;
import org.teacon.slides.renderer.SlideState;
import org.teacon.slides.slide.Slide;

import javax.annotation.Nonnull;

public final class ProjectorScreen extends AbstractContainerScreen<ProjectorContainerMenu> {
    private static final Identifier GUI_TEXTURE = Identifier.fromNamespaceAndPath(Slideshow.ID, "textures/gui/projector.png");

    private static final int URL_MAX_LENGTH = ProjectorBlockEntity.ProjectorBlockEntityData.MAX_LOCATION_LENGTH;
    private static final int COLOR_MAX_LENGTH = 1 << 3;
    private static final int TEXT_COLOR_NORMAL = 0xFFE0E0E0;
    private static final int TEXT_COLOR_INVALID = 0xFFE04B4B;

    private static final Component IMAGE_TEXT = Component.translatable("gui.slide_show.section.image");
    private static final Component OFFSET_TEXT = Component.translatable("gui.slide_show.section.offset");
    private static final Component OTHERS_TEXT = Component.translatable("gui.slide_show.section.others");
    private static final Component URL_TEXT = Component.translatable("gui.slide_show.url");
    private static final Component COLOR_TEXT = Component.translatable("gui.slide_show.color");
    private static final Component WIDTH_TEXT = Component.translatable("gui.slide_show.width");
    private static final Component HEIGHT_TEXT = Component.translatable("gui.slide_show.height");
    private static final Component KEEP_ASPECT_RATIO_TEXT = Component.translatable("gui.slide_show.keep_aspect_ratio");
    private static final Component OFFSET_X_TEXT = Component.translatable("gui.slide_show.offset_x");
    private static final Component OFFSET_Y_TEXT = Component.translatable("gui.slide_show.offset_y");
    private static final Component OFFSET_Z_TEXT = Component.translatable("gui.slide_show.offset_z");
    private static final Component FLIP_TEXT = Component.translatable("gui.slide_show.flip");
    private static final Component ROTATE_TEXT = Component.translatable("gui.slide_show.rotate");
    private static final Component SINGLE_DOUBLE_SIDED_TEXT = Component.translatable("gui.slide_show.single_double_sided");
    private static final TooltipArea[] TOOLTIP_AREAS = {
            new TooltipArea(URL_TEXT, 9, 27, 27, 46),
            new TooltipArea(COLOR_TEXT, 34, 153, 52, 172),
            new TooltipArea(WIDTH_TEXT, 9, 49, 27, 68),
            new TooltipArea(HEIGHT_TEXT, 79, 49, 97, 68),
            new TooltipArea(KEEP_ASPECT_RATIO_TEXT, 149, 49, 167, 68),
            new TooltipArea(OFFSET_X_TEXT, 9, 101, 27, 120),
            new TooltipArea(OFFSET_Y_TEXT, 63, 101, 81, 120),
            new TooltipArea(OFFSET_Z_TEXT, 117, 101, 135, 120),
            new TooltipArea(FLIP_TEXT, 117, 153, 135, 172),
            new TooltipArea(ROTATE_TEXT, 142, 153, 160, 172),
            new TooltipArea(SINGLE_DOUBLE_SIDED_TEXT, 9, 153, 27, 172)
    };

    private EditBox mURLInput;
    private EditBox mColorInput;
    private EditBox mWidthInput;
    private EditBox mHeightInput;
    private EditBox mOffsetXInput;
    private EditBox mOffsetYInput;
    private EditBox mOffsetZInput;

    private Button mSwitchSingleSided;
    private Button mSwitchDoubleSided;
    private Button mKeepAspectChecked;
    private Button mKeepAspectUnchecked;

    private String mImgUrl;
    private int mImageColor;
    private Vector2f mImageSize;
    private Vector3f mImageOffset;
    private boolean mDoubleSided;
    private boolean mKeepAspectRatio;
    private SyncAspectRatio mSyncAspectRatio;
    private ProjectorBlock.InternalRotation mRotation;
    private final ProjectorBlock.InternalRotation mInitialRotation;

    private boolean mInvalidColor;
    private boolean mInvalidWidth;
    private boolean mInvalidHeight;
    private boolean mInvalidOffsetX;
    private boolean mInvalidOffsetY;
    private boolean mInvalidOffsetZ;
    private boolean mSuppressResponders;
    private ImageUrlStatus mImageUrlStatus;

    private final BlockPos blockPos;
    private final ProjectorBlockEntity.ProjectorBlockEntityData data;

    public ProjectorScreen(ProjectorContainerMenu projectorContainerMenu, Inventory inventory, Component component) {
        super(projectorContainerMenu, inventory, component, 176, 217);
        this.blockPos = projectorContainerMenu.getBlockPos();
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            throw new RuntimeException("Error! Client level is null!");
        }
        BlockEntity blockEntity = level.getBlockEntity(blockPos);
        if (blockEntity instanceof ProjectorBlockEntity projectorBlockEntity) {
            this.data = projectorBlockEntity.getProjectorBlockEntityData();
            this.mImgUrl = this.data.location();
            this.mImageColor = this.data.color();
            this.mImageSize = new Vector2f(this.data.width(), this.data.height());
            this.mImageOffset = new Vector3f(this.data.offsetX(), this.data.offsetY(), this.data.offsetZ());
            this.mDoubleSided = this.data.doubleSided();
            this.mKeepAspectRatio = this.data.keepAspectRatio();
            this.mSyncAspectRatio = this.mKeepAspectRatio ? SyncAspectRatio.SYNC_WIDTH_WITH_HEIGHT : SyncAspectRatio.SYNCED;
            this.mRotation = projectorBlockEntity.getBlockState().getValue(ProjectorBlock.ROTATION);
            this.mInitialRotation = this.mRotation;
            this.mImageUrlStatus = getUrlStatus(this.mImgUrl);
        } else {
            this.data = null;
            this.mInitialRotation = ProjectorBlock.InternalRotation.NONE;
        }
    }

    @Override
    protected void init() {
        super.init();
        if (this.data == null) {
            return;
        }
        resetValidationState();
        this.mSuppressResponders = true;

        this.mURLInput = new EditBox(this.font, this.leftPos + 30, this.topPos + 29, 136, 16, URL_TEXT);
        this.mURLInput.setMaxLength(URL_MAX_LENGTH);
        this.mURLInput.setValue(this.mImgUrl);
        this.mURLInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            this.mImgUrl = text;
            this.mImageUrlStatus = getUrlStatus(text);
            this.mURLInput.setTextColor(urlStatusColor(this.mImageUrlStatus));
        });
        this.mURLInput.setTextColor(urlStatusColor(this.mImageUrlStatus));
        addRenderableWidget(this.mURLInput);

        this.mColorInput = new EditBox(this.font, this.leftPos + 55, this.topPos + 155, 56, 16, COLOR_TEXT) {
            @Override
            public void setFocused(boolean focused) {
                super.setFocused(focused);
                if (focused) {
                    this.moveCursorToEnd(false);
                    this.setHighlightPos(0);
                }
            }
        };
        this.mColorInput.setMaxLength(COLOR_MAX_LENGTH);
        this.mColorInput.setValue(String.format("%08X", this.mImageColor));
        this.mColorInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                if (text.length() != COLOR_MAX_LENGTH) {
                    throw new NumberFormatException("Incomplete color: " + text);
                }
                this.mImageColor = Integer.parseUnsignedInt(text, 16);
                this.mInvalidColor = false;
            } catch (Exception e) {
                this.mInvalidColor = true;
            }
            this.mColorInput.setTextColor(fieldTextColor(this.mInvalidColor));
        });
        this.mColorInput.setTextColor(fieldTextColor(this.mInvalidColor));
        addRenderableWidget(this.mColorInput);

        this.mWidthInput = new EditBox(this.font, this.leftPos + 30, this.topPos + 51, 46, 16, WIDTH_TEXT);
        this.mWidthInput.setValue(toOptionalSignedString(this.mImageSize.x));
        this.mWidthInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                Vector2f newSize = new Vector2f(parseFiniteDimension(text), this.mImageSize.y);
                updateOffsetByDimension(newSize);
                this.mInvalidWidth = false;
            } catch (Exception e) {
                this.mInvalidWidth = true;
            }
            this.mWidthInput.setTextColor(fieldTextColor(this.mInvalidWidth));
            if (!this.mInvalidWidth && this.mKeepAspectRatio) {
                this.mSyncAspectRatio = SyncAspectRatio.SYNC_HEIGHT_WITH_WIDTH;
            }
        });
        this.mWidthInput.setTextColor(fieldTextColor(this.mInvalidWidth));
        addRenderableWidget(this.mWidthInput);

        this.mHeightInput = new EditBox(this.font, this.leftPos + 100, this.topPos + 51, 46, 16, HEIGHT_TEXT);
        this.mHeightInput.setValue(toOptionalSignedString(this.mImageSize.y));
        this.mHeightInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                Vector2f newSize = new Vector2f(this.mImageSize.x, parseFiniteDimension(text));
                updateOffsetByDimension(newSize);
                this.mInvalidHeight = false;
            } catch (Exception e) {
                this.mInvalidHeight = true;
            }
            this.mHeightInput.setTextColor(fieldTextColor(this.mInvalidHeight));
            if (!this.mInvalidHeight && this.mKeepAspectRatio) {
                this.mSyncAspectRatio = SyncAspectRatio.SYNC_WIDTH_WITH_HEIGHT;
            }
        });
        this.mHeightInput.setTextColor(fieldTextColor(this.mInvalidHeight));
        addRenderableWidget(this.mHeightInput);

        this.mOffsetXInput = new EditBox(this.font, this.leftPos + 30, this.topPos + 103, 29, 16, OFFSET_X_TEXT);
        this.mOffsetXInput.setValue(toSignedString(this.mImageOffset.x));
        this.mOffsetXInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                this.mImageOffset = new Vector3f(parseFiniteOffset(text), this.mImageOffset.y(), this.mImageOffset.z());
                this.mInvalidOffsetX = false;
            } catch (Exception e) {
                this.mInvalidOffsetX = true;
            }
            this.mOffsetXInput.setTextColor(fieldTextColor(this.mInvalidOffsetX));
        });
        this.mOffsetXInput.setTextColor(fieldTextColor(this.mInvalidOffsetX));
        addRenderableWidget(this.mOffsetXInput);

        this.mOffsetYInput = new EditBox(this.font, this.leftPos + 84, this.topPos + 103, 29, 16, OFFSET_Y_TEXT);
        this.mOffsetYInput.setValue(toSignedString(this.mImageOffset.y));
        this.mOffsetYInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                this.mImageOffset = new Vector3f(this.mImageOffset.x(), parseFiniteOffset(text), this.mImageOffset.z());
                this.mInvalidOffsetY = false;
            } catch (Exception e) {
                this.mInvalidOffsetY = true;
            }
            this.mOffsetYInput.setTextColor(fieldTextColor(this.mInvalidOffsetY));
        });
        this.mOffsetYInput.setTextColor(fieldTextColor(this.mInvalidOffsetY));
        addRenderableWidget(this.mOffsetYInput);

        this.mOffsetZInput = new EditBox(this.font, this.leftPos + 138, this.topPos + 103, 29, 16, OFFSET_Z_TEXT);
        this.mOffsetZInput.setValue(toSignedString(this.mImageOffset.z));
        this.mOffsetZInput.setResponder(text -> {
            if (this.mSuppressResponders) {
                return;
            }
            try {
                this.mImageOffset = new Vector3f(this.mImageOffset.x(), this.mImageOffset.y(), parseFiniteOffset(text));
                this.mInvalidOffsetZ = false;
            } catch (Exception e) {
                this.mInvalidOffsetZ = true;
            }
            this.mOffsetZInput.setTextColor(fieldTextColor(this.mInvalidOffsetZ));
        });
        this.mOffsetZInput.setTextColor(fieldTextColor(this.mInvalidOffsetZ));
        addRenderableWidget(this.mOffsetZInput);

        addRenderableWidget(new Button(this.leftPos + 117, this.topPos + 153, 179, 153, 18, 19, FLIP_TEXT,
                () -> updateOffsetByRotation(this.mRotation.flip())));

        addRenderableWidget(new Button(this.leftPos + 142, this.topPos + 153, 179, 173, 18, 19, ROTATE_TEXT,
                () -> updateOffsetByRotation(this.mRotation.compose(Rotation.CLOCKWISE_90))));

        this.mSwitchSingleSided = new Button(this.leftPos + 9, this.topPos + 153, 179, 113, 18, 19,
                SINGLE_DOUBLE_SIDED_TEXT, () -> {
            if (this.mDoubleSided) {
                updateDoubleSided(false);
            }
        });
        this.mSwitchSingleSided.setVisible(this.mDoubleSided);
        addRenderableWidget(this.mSwitchSingleSided);

        this.mSwitchDoubleSided = new Button(this.leftPos + 9, this.topPos + 153, 179, 133, 18, 19,
                SINGLE_DOUBLE_SIDED_TEXT, () -> {
            if (!this.mDoubleSided) {
                updateDoubleSided(true);
            }
        });
        this.mSwitchDoubleSided.setVisible(!this.mDoubleSided);
        addRenderableWidget(this.mSwitchDoubleSided);

        this.mKeepAspectChecked = new Button(this.leftPos + 149, this.topPos + 49, 179, 93, 18, 19,
                KEEP_ASPECT_RATIO_TEXT, () -> {
            if (this.mKeepAspectRatio) {
                updateKeepAspectRatio(false);
            }
        });
        this.mKeepAspectChecked.setVisible(this.mKeepAspectRatio);
        addRenderableWidget(this.mKeepAspectChecked);

        this.mKeepAspectUnchecked = new Button(this.leftPos + 149, this.topPos + 49, 179, 73, 18, 19,
                KEEP_ASPECT_RATIO_TEXT, () -> {
            if (!this.mKeepAspectRatio) {
                updateKeepAspectRatio(true);
            }
        });
        this.mKeepAspectUnchecked.setVisible(!this.mKeepAspectRatio);
        addRenderableWidget(this.mKeepAspectUnchecked);

        this.mSuppressResponders = false;
        setInitialFocus(this.mURLInput);
    }

    private void resetValidationState() {
        this.mImageUrlStatus = getUrlStatus(this.mImgUrl);
        this.mInvalidColor = false;
        this.mInvalidWidth = !ProjectorBlockEntity.ProjectorBlockEntityData.isValidDimension(this.mImageSize.x);
        this.mInvalidHeight = !ProjectorBlockEntity.ProjectorBlockEntityData.isValidDimension(this.mImageSize.y);
        this.mInvalidOffsetX = !ProjectorBlockEntity.ProjectorBlockEntityData.isValidOffset(this.mImageOffset.x);
        this.mInvalidOffsetY = !ProjectorBlockEntity.ProjectorBlockEntityData.isValidOffset(this.mImageOffset.y);
        this.mInvalidOffsetZ = !ProjectorBlockEntity.ProjectorBlockEntityData.isValidOffset(this.mImageOffset.z);
    }

    @Override
    protected void containerTick() {
        if (this.data != null) {
            if (!this.mURLInput.isFocused()) {
                if (mSyncAspectRatio != SyncAspectRatio.SYNCED && !mInvalidWidth && !mInvalidHeight) {
                    Slide slide = SlideState.getSlide(mImgUrl);
                    float aspect = slide == null ? Float.NaN : slide.getImageAspectRatio();
                    if (!Float.isNaN(aspect)) {
                        if (mSyncAspectRatio == SyncAspectRatio.SYNC_WIDTH_WITH_HEIGHT) {
                            Vector2f newSizeByHeight = new Vector2f(mImageSize.y * aspect, mImageSize.y);
                            updateOffsetByDimension(newSizeByHeight);
                            if (!this.mWidthInput.isFocused()) {
                                setDimensionInputValue(this.mWidthInput, newSizeByHeight.x);
                            }
                        }
                        if (mSyncAspectRatio == SyncAspectRatio.SYNC_HEIGHT_WITH_WIDTH) {
                            Vector2f newSizeByWidth = new Vector2f(mImageSize.x, mImageSize.x / aspect);
                            updateOffsetByDimension(newSizeByWidth);
                            if (!this.mHeightInput.isFocused()) {
                                setDimensionInputValue(this.mHeightInput, newSizeByWidth.y);
                            }
                        }
                        mSyncAspectRatio = SyncAspectRatio.SYNCED;
                    }
                }
            }
        }
    }

    @Override
    public boolean keyPressed(@Nonnull KeyEvent event) {
        if (this.data != null && event.isEscape()) {
            if (minecraft.player != null) {
                minecraft.player.closeContainer();
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractBackground(@Nonnull GuiGraphicsExtractor gui) {
        super.extractBackground(gui);
        if (this.data != null) {
            gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, this.leftPos, this.topPos, 0.0F, 0.0F,
                    this.imageWidth, this.imageHeight, 256, 256);
            if (this.mImageUrlStatus == ImageUrlStatus.INVALID) {
                gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, this.leftPos + 9, this.topPos + 27, 179.0F, 53.0F,
                        18, 19, 256, 256);
            }
        }
    }

    @Override
    protected void extractLabels(@Nonnull GuiGraphicsExtractor gui) {
        if (this.data != null) {
            int alpha = this.mImageColor >>> 24;
            if (alpha > 0) {
                int red = (this.mImageColor >> 16) & 255, green = (this.mImageColor >> 8) & 255, blue = this.mImageColor & 255;
                int tint = (alpha << 24) | (red << 16) | (green << 8) | blue;
                gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, 38, 157, 180.0F, 194.0F, 10, 10, 256, 256, tint);
                gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, 82, 185, 180.0F, 194.0F, 17, 17, 256, 256, tint);
            }

            gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, 82, 185, 202.0F, 194.0F - this.mRotation.ordinal() * 20,
                    17, 17, 256, 256);

            drawCenteredStringWithoutShadow(gui, this.font, IMAGE_TEXT, 12);
            drawCenteredStringWithoutShadow(gui, this.font, OFFSET_TEXT, 86);
            drawCenteredStringWithoutShadow(gui, this.font, OTHERS_TEXT, 138);

            int mouseX = gui.mouseX();
            int mouseY = gui.mouseY();
            int offsetX = mouseX - this.leftPos, offsetY = mouseY - this.topPos;
            for (TooltipArea area : TOOLTIP_AREAS) {
                if (area.contains(offsetX, offsetY)) {
                    gui.setTooltipForNextFrame(this.font, area.text(), mouseX, mouseY);
                    break;
                }
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.data != null) {
            if (this.mWidthInput.isMouseOver(mouseX, mouseY)) {
                if (!this.mInvalidWidth) {
                    this.mWidthInput.setValue(toOptionalSignedString(Math.round(this.mImageSize.x * 2.0 + scrollY) * 0.5f));
                    if (this.mKeepAspectRatio) {
                        this.mSyncAspectRatio = SyncAspectRatio.SYNC_HEIGHT_WITH_WIDTH;
                    }
                    return true;
                }
            } else if (this.mHeightInput.isMouseOver(mouseX, mouseY)) {
                if (!this.mInvalidHeight) {
                    this.mHeightInput.setValue(toOptionalSignedString(Math.round(this.mImageSize.y * 2.0 + scrollY) * 0.5f));
                    if (this.mKeepAspectRatio) {
                        this.mSyncAspectRatio = SyncAspectRatio.SYNC_WIDTH_WITH_HEIGHT;
                    }
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        super.removed();
        if (this.data != null) {
            String location = this.data.location();
            if (this.mImageUrlStatus == ImageUrlStatus.NORMAL) {
                location = this.mImgUrl;
            } else if (this.mImageUrlStatus == ImageUrlStatus.EMPTY) {
                location = "";
            }
            int color = this.mInvalidColor ? this.data.color() : this.mImageColor;
            float width = this.mInvalidWidth ? this.data.width() : this.mImageSize.x();
            float height = this.mInvalidHeight ? this.data.height() : this.mImageSize.y();
            float offsetX = this.mInvalidOffsetX ? this.data.offsetX() : this.mImageOffset.x();
            float offsetY = this.mInvalidOffsetY ? this.data.offsetY() : this.mImageOffset.y();
            float offsetZ = this.mInvalidOffsetZ ? this.data.offsetZ() : this.mImageOffset.z();
            ProjectorBlockEntity.ProjectorBlockEntityData networkData =
                    new ProjectorBlockEntity.ProjectorBlockEntityData(location, color, width, height,
                            offsetX, offsetY, offsetZ, this.mDoubleSided, this.mKeepAspectRatio);
            if (networkData.equals(this.data) && this.mRotation == this.mInitialRotation) {
                return;
            }
            Level level = Minecraft.getInstance().level;
            if (level != null && level.getBlockEntity(this.blockPos) instanceof ProjectorBlockEntity blockEntity) {
                blockEntity.setClientData(networkData);
                BlockState blockState = blockEntity.getBlockState().setValue(ProjectorBlock.ROTATION, mRotation);
                level.setBlock(this.blockPos, blockState, ProjectorBlock.UPDATE_NONE);
            }
            if (minecraft.getConnection() != null) {
                UpdatePayloadClient.send(new UpdatePayload(blockPos, networkData, mRotation));
            }
        }
    }

    private void setDimensionInputValue(EditBox input, float value) {
        boolean previous = this.mSuppressResponders;
        this.mSuppressResponders = true;
        try {
            input.setValue(toOptionalSignedString(value));
        } finally {
            this.mSuppressResponders = previous;
        }
    }

    private void updateOffsetByRotation(ProjectorBlock.InternalRotation newRotation) {
        updateOffsetInputs(mImageSize, newRotation);
        mRotation = newRotation;
    }

    private void updateOffsetByDimension(Vector2f newDimension) {
        updateOffsetInputs(newDimension, mRotation);
        mImageSize = newDimension;
    }

    private void updateOffsetInputs(Vector2f size, ProjectorBlock.InternalRotation rotation) {
        if (!mInvalidOffsetX && !mInvalidOffsetY && !mInvalidOffsetZ) {
            Vector3f absolute = relativeToAbsolute(mImageOffset, mImageSize, mRotation);
            Vector3f newRelative = absoluteToRelative(absolute, size, rotation);
            this.mOffsetXInput.setValue(toSignedString(newRelative.x()));
            this.mOffsetYInput.setValue(toSignedString(newRelative.y()));
            this.mOffsetZInput.setValue(toSignedString(newRelative.z()));
        }
    }

    private void updateDoubleSided(boolean doubleSided) {
        mDoubleSided = doubleSided;
        this.mSwitchSingleSided.setVisible(doubleSided);
        this.mSwitchDoubleSided.setVisible(!doubleSided);
    }

    private void updateKeepAspectRatio(boolean keepAspectRatio) {
        mKeepAspectRatio = keepAspectRatio;
        this.mKeepAspectUnchecked.setVisible(!keepAspectRatio);
        this.mKeepAspectChecked.setVisible(keepAspectRatio);
        mSyncAspectRatio = mKeepAspectRatio ? SyncAspectRatio.SYNC_WIDTH_WITH_HEIGHT : SyncAspectRatio.SYNCED;
    }

    private static ImageUrlStatus getUrlStatus(String text) {
        if (StringUtils.isBlank(text)) {
            return ImageUrlStatus.EMPTY;
        }
        return SlideState.createURI(text) != null ? ImageUrlStatus.NORMAL : ImageUrlStatus.INVALID;
    }

    private static int urlStatusColor(ImageUrlStatus status) {
        return switch (status) {
            case NORMAL -> TEXT_COLOR_NORMAL;
            case INVALID -> 0xFFFF0000;
            case EMPTY -> 0xFFFFFFFF;
        };
    }

    private static int fieldTextColor(boolean invalid) {
        return invalid ? TEXT_COLOR_INVALID : TEXT_COLOR_NORMAL;
    }

    private static void drawCenteredStringWithoutShadow(GuiGraphicsExtractor gui, Font renderer, Component string, int y) {
        gui.text(renderer, string.getString(), (88 - renderer.width(string) / 2), y, 0xFF404040, false);
    }

    private static float parseFiniteDimension(String text) {
        float value = Float.parseFloat(text);
        if (!ProjectorBlockEntity.ProjectorBlockEntityData.isValidDimension(value)) {
            throw new NumberFormatException("Invalid dimension: " + text);
        }
        return value;
    }

    private static float parseFiniteOffset(String text) {
        float value = Float.parseFloat(text);
        if (!ProjectorBlockEntity.ProjectorBlockEntityData.isValidOffset(value)) {
            throw new NumberFormatException("Invalid offset: " + text);
        }
        return value;
    }

    private static String toOptionalSignedString(float f) {
        return Float.toString(Math.round(f * 1.0E3F) / 1.0E3F);
    }

    private static String toSignedString(float f) {
        return Float.isNaN(f) ? String.valueOf(f) : Math.copySign(1.0F, f) <= 0 ? "-" + Math.round(0.0F - f * 1.0E3F) / 1.0E3F : "+" + Math.round(f * 1.0E3F) / 1.0E3F;
    }

    private static Vector3f relativeToAbsolute(Vector3f relatedOffset, Vector2f size, ProjectorBlock.InternalRotation rotation) {
        Vector4f center = new Vector4f(0.5F * size.x, 0.0F, 0.5F * size.y, 1.0F);
        center.mul(new Matrix4f().translate(relatedOffset.x(), -relatedOffset.z(), -relatedOffset.y()));
        center.mul(new Matrix4f().translate(-0.5F, 0.0F, 0.5F - size.y()));
        rotation.transform(center);
        return new Vector3f(center.x() / center.w(), center.y() / center.w(), center.z() / center.w());
    }

    private static Vector3f absoluteToRelative(Vector3f absoluteOffset, Vector2f size, ProjectorBlock.InternalRotation rotation) {
        Vector4f center = new Vector4f(absoluteOffset, 1.0F);
        rotation.invert().transform(center);
        center.mul(new Matrix4f().translate(0.5F, 0.0F, -0.5F + size.y()));
        center.mul(new Matrix4f().translate(-0.5F * size.x, 0.0F, -0.5F * size.y));
        return new Vector3f(center.x() / center.w(), -center.z() / center.w(), -center.y() / center.w());
    }

    private record TooltipArea(Component text, int minX, int minY, int maxX, int maxY) {
        boolean contains(int x, int y) {
            return x >= minX && y >= minY && x < maxX && y < maxY;
        }
    }

    private static class Button extends AbstractButton {
        private final Runnable callback;
        private final Component msg;
        private final int u;
        private final int v;

        public Button(int x, int y, int u, int v, int width, int height, Component msg, Runnable callback) {
            super(x, y, width, height, msg);
            this.callback = callback;
            this.msg = msg;
            this.u = u;
            this.v = v;
        }

        @Override
        public void onPress(@Nonnull InputWithModifiers input) {
            callback.run();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor gui) {
            int a = Math.clamp(Math.round(this.alpha * 255.0F), 0, 255);
            int color = (a << 24) | 0xFFFFFF;
            gui.blit(GuiPipeline.TEXTURED, GUI_TEXTURE, getX(), getY(), (float) u, (float) v,
                    width, height, 256, 256, color);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, msg);
        }
    }

    private enum ImageUrlStatus {
        NORMAL, INVALID, EMPTY
    }

    private enum SyncAspectRatio {
        SYNCED, SYNC_WIDTH_WITH_HEIGHT, SYNC_HEIGHT_WITH_WIDTH
    }
}
