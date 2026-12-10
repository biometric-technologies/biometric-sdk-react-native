#import <React/RCTViewManager.h>

@interface RCT_EXTERN_MODULE(HeadTurnLivenessViewManager, RCTViewManager)

RCT_EXPORT_VIEW_PROPERTY(camera, NSString)
RCT_EXPORT_VIEW_PROPERTY(serverChallenge, NSString)
RCT_EXPORT_VIEW_PROPERTY(active, BOOL)
RCT_EXPORT_VIEW_PROPERTY(onProgress, RCTDirectEventBlock)
RCT_EXPORT_VIEW_PROPERTY(onResult, RCTDirectEventBlock)

@end
